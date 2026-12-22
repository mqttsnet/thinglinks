package com.mqttsnet.basic.i18n;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 接口提示消息的多语言转换。
 *
 * <p>业务代码里的提示统一写中文，响应写出前再按请求语言查表转换，业务代码不用改。
 * 对照表是各模块 classpath 下的 {@code i18n/message.en-US.json}，键是中文原文，值是译文；
 * 原文里由运行时填入的部分写成 {@code {0}}、{@code {1}}。同名文件会合并，所以每个模块可以各带一份。
 *
 * <p>查不到译文时原样返回中文，不影响接口结果。
 *
 * @author mqttsnet
 */
@Slf4j
public final class MessageTranslator {

    private static final String RESOURCE = "i18n/message.%s.json";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)}");
    /**
     * 超长内容多半是堆栈或透传数据，不做匹配
     */
    private static final int MAX_LENGTH = 2000;
    /**
     * 填入的内容本身也可能是一条提示，最多再转换几层
     */
    private static final int MAX_DEPTH = 3;

    private MessageTranslator() {
    }

    /**
     * 转换提示消息。
     *
     * @param message 原文
     * @param locale  请求语言，例如 {@code en-US}；为空或不支持时返回原文
     * @return 译文，没有译文时返回原文
     */
    public static String translate(String message, String locale) {
        if (message == null || message.length() > MAX_LENGTH || !isEnglish(locale) || !hasChinese(message)) {
            return message;
        }
        return English.CATALOG.translate(message, 0);
    }

    private static boolean isEnglish(String locale) {
        return locale != null && locale.trim().toLowerCase(Locale.ROOT).startsWith("en");
    }

    private static boolean hasChinese(String text) {
        return text.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
    }

    /**
     * 第一次有英文请求时才加载
     */
    private static final class English {
        private static final Catalog CATALOG = Catalog.load("en-US");
    }

    static final class Catalog {
        private final Map<String, String> exact = new HashMap<>();
        private final List<Template> templates = new ArrayList<>();

        Catalog(Map<String, String> messages) {
            messages.forEach((source, target) -> {
                if (PLACEHOLDER.matcher(source).find()) {
                    templates.add(new Template(source, target));
                } else {
                    exact.put(source, target);
                }
            });
            // 固定文字越多越具体，先匹配
            templates.sort(Comparator.comparingInt(Template::literalLength).reversed());
        }

        static Catalog load(String locale) {
            Map<String, String> messages = new HashMap<>();
            ObjectMapper mapper = new ObjectMapper();
            try {
                ClassLoader loader = MessageTranslator.class.getClassLoader();
                Enumeration<URL> urls = loader.getResources(RESOURCE.formatted(locale));
                while (urls.hasMoreElements()) {
                    try (InputStream in = urls.nextElement().openStream()) {
                        messages.putAll(mapper.readValue(in, new TypeReference<Map<String, String>>() {
                        }));
                    }
                }
            } catch (Exception e) {
                log.warn("[i18n] 提示消息对照表加载失败，locale={}", locale, e);
            }
            log.info("[i18n] 提示消息对照表 locale={} 共 {} 条", locale, messages.size());
            return new Catalog(messages);
        }

        String translate(String message, int depth) {
            String text = message.trim();
            String target = exact.get(text);
            if (target != null) {
                return target;
            }
            for (Template template : templates) {
                List<String> args = template.match(text);
                if (args != null) {
                    return template.render(args, arg ->
                            depth < MAX_DEPTH && hasChinese(arg) ? translate(arg, depth + 1) : arg);
                }
            }
            return translateParts(message, depth);
        }

        /**
         * 多条校验提示会用分号连成一句，逐条转换
         */
        private String translateParts(String message, int depth) {
            if (depth >= MAX_DEPTH || !(message.contains(";") || message.contains("；"))) {
                return message;
            }
            List<String> parts = new ArrayList<>();
            for (String part : message.split("[;；]")) {
                if (!part.isBlank()) {
                    parts.add(translate(part.trim(), depth + 1));
                }
            }
            return String.join("; ", parts);
        }
    }

    /**
     * 带占位符的提示。按固定文字依次定位，不用正则，耗时与消息长度成正比。
     */
    static final class Template {
        private final List<String> literals = new ArrayList<>();
        private final List<Integer> indexes = new ArrayList<>();
        private final String target;
        private final int literalLength;

        Template(String source, String target) {
            this.target = target;
            Matcher matcher = PLACEHOLDER.matcher(source);
            int from = 0;
            while (matcher.find()) {
                literals.add(source.substring(from, matcher.start()));
                indexes.add(Integer.parseInt(matcher.group(1)));
                from = matcher.end();
            }
            literals.add(source.substring(from));
            this.literalLength = literals.stream().mapToInt(String::length).sum();
        }

        int literalLength() {
            return literalLength;
        }

        List<String> match(String text) {
            String head = literals.getFirst();
            String tail = literals.getLast();
            if (text.length() < literalLength || !text.startsWith(head) || !text.endsWith(tail)) {
                return null;
            }
            int end = text.length() - tail.length();
            int from = head.length();
            List<String> args = new ArrayList<>(indexes.size());
            for (int i = 1; i < literals.size() - 1; i++) {
                int at = text.indexOf(literals.get(i), from);
                if (at < 0 || at + literals.get(i).length() > end) {
                    return null;
                }
                args.add(text.substring(from, at));
                from = at + literals.get(i).length();
            }
            if (from > end) {
                return null;
            }
            args.add(text.substring(from, end));
            return args;
        }

        String render(List<String> args, java.util.function.UnaryOperator<String> convert) {
            return PLACEHOLDER.matcher(target).replaceAll(m -> {
                int position = indexes.indexOf(Integer.parseInt(m.group(1)));
                return Matcher.quoteReplacement(position < 0 ? m.group() : convert.apply(args.get(position)));
            });
        }
    }
}
