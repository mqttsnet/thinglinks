package com.mqttsnet.thinglinks.gateway.cache;

import com.mqttsnet.thinglinks.system.facade.DefResourceFacade;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.springframework.web.util.pattern.PatternParseException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 定时加载网关路由权限；刷新失败时继续使用上次成功加载的规则。
 *
 * <p>这里只是"接口 → 权限码"的登记数据，用户持有哪些权限码另行查询。沿用旧规则只会推迟登记变更生效，
 * 与两次刷新之间的行为相同；若因 system 服务短暂不可用就拒绝全部请求，会把单个服务故障放大成整个平台不可用。
 */
@Component
@Slf4j
public class ResourceApiLocalCache {
    private record Rule(PathPattern pattern, Set<String> permissions) {}

    /** 每次刷新构造新索引，发布后只读。相同路径的多组权限须分别满足。 */
    private static final class MethodRules {
        private static final Pattern TEMPLATE_MARKER = Pattern.compile("[*?{]");
        private final Map<String, List<Rule>> exact = new HashMap<>();
        private final Map<String, List<Rule>> templates = new HashMap<>();
        private final Map<String, List<Rule>> operations = new HashMap<>();

        private int longestPrefix;
        private boolean invalidTemplate;
        private boolean invalidOperation;

        void add(String uri, Set<String> codes) {
            boolean operation = !TEMPLATE_MARKER.matcher(uri.replace("/{id}", "")).find();
            try {
                var rule = new Rule(PathPatternParser.defaultInstance.parse(uri), Set.copyOf(codes));
                if (!rule.pattern().hasPatternSyntax()) {
                    exact.computeIfAbsent(uri, key -> new ArrayList<>()).add(rule);
                    return;
                }
                var marker = TEMPLATE_MARKER.matcher(uri);
                int delimiter = marker.find() ? uri.lastIndexOf('/', marker.start()) : -1;
                String prefix = delimiter < 0 ? "" : uri.substring(0, delimiter);
                longestPrefix = Math.max(longestPrefix, prefix.length());
                templates.computeIfAbsent(prefix, key -> new ArrayList<>()).add(rule);
                // 敏感操作只允许显式登记的 HTTP 方法、固定路径和数值 id。
                if (operation) {
                    PathPattern numericId = PathPatternParser.defaultInstance.parse(uri.replace("/{id}", "/{id:[0-9]+}"));
                    operations.computeIfAbsent(prefix, key -> new ArrayList<>()).add(new Rule(numericId, rule.permissions()));
                }
            } catch (PatternParseException e) {
                // 旧规则会阻止同 HTTP 方法的授权；保持该范围，避免一条坏模板影响其它方法。
                invalidTemplate = true;
                invalidOperation |= operation;
                log.warn("[gateway.auth] 资源权限路径规则无效 uri={}", uri, e);
            }
        }

        void collect(PathContainer request, String literal, boolean privileged, List<Set<String>> result) {
            if (privileged ? invalidOperation : invalidTemplate) {
                throw new IllegalStateException("请求方法的资源权限规则无效");
            }
            collectMatches(exact.get(literal), request, result);
            var patterns = privileged ? operations : templates;
            if (patterns.isEmpty()) {
                return;
            }
            collectMatches(patterns.get(""), request, result);
            // 仅评估固定前缀与请求路径段边界一致的模板，如 /base/org/{id}。
            for (int end = literal.indexOf('/', 1); end > 0 && end <= longestPrefix; end = literal.indexOf('/', end + 1)) {
                collectMatches(patterns.get(literal.substring(0, end)), request, result);
            }
            if (!literal.isEmpty() && literal.length() <= longestPrefix) {
                collectMatches(patterns.get(literal), request, result);
            }
        }

        private static void collectMatches(List<Rule> rules, PathContainer request, List<Set<String>> result) {
            if (rules != null) {
                for (Rule rule : rules) {
                    if (rule.pattern().matches(request)) {
                        result.add(rule.permissions());
                    }
                }
            }
        }
    }

    private static String literalLookupPath(String raw, PathContainer request) {
        if (raw.indexOf('%') < 0 && raw.indexOf(';') < 0) {
            return raw;
        }
        // Spring 对每段分别解码并忽略矩阵参数。最终用原始分段匹配，保留编码分隔符的语义。
        StringBuilder path = new StringBuilder(raw.length());
        for (var element : request.elements()) {
            path.append(element instanceof PathContainer.PathSegment segment ? segment.valueToMatch() : element.value());
        }
        return path.toString();
    }

    private final DefResourceFacade defResourceFacade;
    private volatile Map<String, MethodRules> snapshot;

    public ResourceApiLocalCache(DefResourceFacade defResourceFacade) {
        this.defResourceFacade = defResourceFacade;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        refresh();
    }

    @Scheduled(fixedDelayString = "${gateway.resource-api.refresh-ms:60000}",
               initialDelayString = "${gateway.resource-api.refresh-ms:60000}")
    public synchronized void refresh() {
        try {
            snapshot = load();
        } catch (Exception e) {
            log.warn("[gateway.auth] 资源权限刷新失败，继续使用上次成功加载的规则", e);
        }
    }

    public List<Set<String>> matchingPermissions(String method, String path, boolean privileged) {
        Map<String, MethodRules> current = snapshot;
        if (current == null) {
            current = loadInitial();
        }
        String normalized = method.toUpperCase(Locale.ROOT);
        MethodRules specific = current.get(normalized);
        MethodRules any = privileged || "ALL".equals(normalized) ? null : current.get("ALL");
        if (specific == null && any == null) {
            return List.of();
        }
        PathContainer request = PathContainer.parsePath(path);
        String literal = literalLookupPath(path, request);
        List<Set<String>> result = new ArrayList<>();
        if (specific != null) {
            specific.collect(request, literal, privileged, result);
        }
        if (any != null) {
            any.collect(request, literal, false, result);
        }
        return result;
    }

    private synchronized Map<String, MethodRules> loadInitial() {
        if (snapshot == null) {
            snapshot = load();
        }
        return snapshot;
    }

    private Map<String, MethodRules> load() {
        var rules = Objects.requireNonNull(defResourceFacade.listAllApi(), "资源权限数据不可用");
        Map<String, MethodRules> methods = new HashMap<>();
        rules.forEach((route, permissions) -> {
            int separator = route.lastIndexOf("###");
            if (separator >= 0) {
                String method = route.substring(separator + 3).toUpperCase(Locale.ROOT);
                methods.computeIfAbsent(method, key -> new MethodRules()).add(route.substring(0, separator), permissions);
            }
        });
        return Map.copyOf(methods);
    }
}
