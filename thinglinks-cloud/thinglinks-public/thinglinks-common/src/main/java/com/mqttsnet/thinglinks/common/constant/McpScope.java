package com.mqttsnet.thinglinks.common.constant;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 凭证作用域码。
 *
 * <p>放在 common 而不是 ai 服务里，是因为三方都要用它：网关按凭证写作用域头、
 * system 在签发凭证时校验用户勾的码、ai 在调用时判定。各自维护一份的话，
 * 控制台能勾到一个代码里不存在的码，或者反过来——而两种漂移都没有报错。
 *
 * <p>限的是<b>能调用哪些工具</b>，不是能看到哪些数据——只开了设备域的凭证，
 * 依然看得到本企业全部设备。组织级数据权限在这条链路上不生效，那是另一件事。
 *
 * <p>分档按<b>敏感度</b>而不是按能力域：三个平台域内部是混的，
 * 比如「我的站内信」和「全员实名清单」同属组织域，绑在一个开关上等于没有开关。
 * 因此凡 {@code get_my_*} 这类只读到调用者本人数据的工具统一归 {@link #PLATFORM_SELF}，
 * 会横向读到他人的单独成档。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
public final class McpScope {

    /**
     * 全部能力，<b>含将来新增的</b>。
     *
     * <p>与「把当前全部码逐个列出」语义不同：新增一个域时，存 {@code *} 的凭证自动获得，
     * 而显式枚举的不会。用户点「全选」时存的必须是这个，否则加了新域之后
     * 界面显示全勾、行为却少一个，没有任何地方会提示他。
     */
    public static final String ALL = "*";

    /** 只读到调用者本人的身份、权限、账号、企业、应用、登录与操作记录、站内信 */
    public static final String PLATFORM_SELF = "platform:self";
    /** 组织架构与全员实名清单。数据外泄的首要目标，必须能单独关掉 */
    public static final String ORG_DIRECTORY = "org:directory";
    /** 全企业操作审计：谁在什么时候动过什么 */
    public static final String PLATFORM_AUDIT = "platform:audit";
    /** 权限反查：某个权限码有谁持有 */
    public static final String PLATFORM_PERMISSION = "platform:permission";
    /** 设备、物模型、影子、分组、位置、命令历史、版本分布 */
    public static final String IOT_DEVICE = "iot:device";
    /** 时序、区间统计、跨设备对比 */
    public static final String IOT_METRIC = "iot:metric";
    /** 规则、条件与阈值、告警记录、触发统计、桥接追踪 */
    public static final String IOT_RULE = "iot:rule";
    /** OTA 升级任务、逐设备结果、升级包 */
    public static final String IOT_OTA = "iot:ota";
    /** 可视化大屏 */
    public static final String IOT_VIEW = "iot:view";

    /**
     * 不受作用域约束，任何凭证都可调用。
     *
     * <p>目前只有接入自检：把它纳入作用域，「凭证配错了」就成了不可解释的状态——
     * 用户连不上，问模型，模型也查不了。
     */
    public static final String UNRESTRICTED = "";

    /**
     * 全部已知的码。用于校验凭证里存的值，以及和控制台可选项对账。
     *
     * <p><b>这些码是外部契约</b>：签发出去就存在用户的凭证记录里，不能改名，
     * 也不能拿退役的码去表达新含义。要改名就得写迁移把存量数据一起改。
     */
    public static final Set<String> KNOWN = Set.of(PLATFORM_SELF, ORG_DIRECTORY, PLATFORM_AUDIT,
            PLATFORM_PERMISSION, IOT_DEVICE, IOT_METRIC, IOT_RULE, IOT_OTA, IOT_VIEW);

    /**
     * 码 → 控制台展示名。
     *
     * <p>与 {@link #KNOWN} 同源：控制台的可选项由服务端下发，前端不硬编码这张表。
     * 前端各写一份的话，加了新域而前端没跟上，用户就永远勾不到它——
     * 表现是「这个能力开不了」，查起来会先怀疑后端。
     */
    public static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        LABELS.put(PLATFORM_SELF, "我的账号与身份");
        LABELS.put(ORG_DIRECTORY, "组织架构与成员名单");
        LABELS.put(PLATFORM_AUDIT, "操作审计");
        LABELS.put(PLATFORM_PERMISSION, "权限反查");
        LABELS.put(IOT_DEVICE, "设备与物模型");
        LABELS.put(IOT_METRIC, "时序与统计");
        LABELS.put(IOT_RULE, "规则与告警");
        LABELS.put(IOT_OTA, "OTA 升级");
        LABELS.put(IOT_VIEW, "可视化大屏");
    }

    private McpScope() {
    }

    /**
     * 凭证的作用域是否覆盖某个工具。
     *
     * @param granted 凭证上存的作用域，逗号分隔；{@code null} 或空按 {@link #ALL} 处理
     *                ——存量凭证没有这个字段，当成全开才不会一升级就全部失效
     * @param required 工具声明的码，{@link #UNRESTRICTED} 表示不受约束
     * @return 允许调用为 true
     */
    public static boolean allows(String granted, String required) {
        if (UNRESTRICTED.equals(required)) {
            return true;
        }
        if (granted == null || granted.isBlank() || ALL.equals(granted.trim())) {
            return true;
        }
        for (String code : granted.split(",")) {
            // 认不出的码一律忽略，绝不当成放行：反过来写的话，一次域重命名
            // 就会让全部存量凭证变成全开，而且完全静默
            if (required.equals(code.trim())) {
                return true;
            }
        }
        return false;
    }
}
