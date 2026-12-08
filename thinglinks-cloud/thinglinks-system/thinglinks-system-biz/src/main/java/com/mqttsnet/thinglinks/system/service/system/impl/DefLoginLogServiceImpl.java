package com.mqttsnet.thinglinks.system.service.system.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.http.useragent.Browser;
import cn.hutool.http.useragent.OS;
import cn.hutool.http.useragent.UserAgent;
import cn.hutool.http.useragent.UserAgentUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.database.mybatis.conditions.query.LbQueryWrap;
import com.mqttsnet.basic.log.util.AddressUtil;
import com.mqttsnet.basic.utils.DateUtils;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.system.entity.system.DefLoginLog;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUser;
import com.mqttsnet.thinglinks.system.manager.system.DefLoginLogManager;
import com.mqttsnet.thinglinks.system.manager.tenant.DefUserManager;
import com.mqttsnet.thinglinks.system.service.system.DefLoginLogService;
import com.mqttsnet.thinglinks.system.vo.save.system.DefLoginLogSaveVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.LocalDateTime;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * <p>
 * 业务实现类
 * 登录日志
 * </p>
 *
 * @author mqttsnet
 * @date 2021-11-12
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@DS(DsConstant.DEFAULTS)
public class DefLoginLogServiceImpl extends SuperServiceImpl<DefLoginLogManager, Long, DefLoginLog> implements DefLoginLogService {
    /**
     * 时间窗上限。再长的窗口对「最近谁登过我的账号」没有帮助，只会让扫描量失控
     */
    private static final int MAX_DAYS = 180;

    /**
     * 返回条数上限。这是本服务第一个可能返回大量记录的查询，上限必须在服务端兜底，
     * 不能只靠调用方自觉
     */
    private static final int MAX_LIMIT = 100;

    /**
     * 参数缺失时的兜底。刻意取小值而不是上限——缺省应该是最省的那一档，
     * 让「没传参数」失败在数据太少而不是扫全表上
     */
    private static final int DEFAULT_DAYS = 30;

    private static final int DEFAULT_LIMIT = 20;

    private static final Supplier<Stream<String>> BROWSER = () -> Stream.of(
            "Chrome", "Firefox", "Microsoft Edge", "Safari", "Opera"
    );
    private static final Supplier<Stream<String>> OPERATING_SYSTEM = () -> Stream.of(
            "Android", "Linux", "Mac OS X", "Ubuntu", "Windows 10", "Windows 8", "Windows 7", "Windows XP", "Windows Vista"
    );
    private final DefUserManager defUserManager;

    private static String simplifyOperatingSystem(String operatingSystem) {
        return OPERATING_SYSTEM.get().parallel().filter(b -> StrUtil.containsIgnoreCase(operatingSystem, b)).findAny().orElse(operatingSystem);
    }

    private static String simplifyBrowser(String browser) {
        return BROWSER.get().parallel().filter(b -> StrUtil.containsIgnoreCase(browser, b)).findAny().orElse(browser);
    }

    @Override
    protected <SaveVO> DefLoginLog saveBefore(SaveVO saveVO) {
        DefLoginLogSaveVO defLoginLogSaveVO = (DefLoginLogSaveVO) saveVO;
        DefLoginLog defLoginLog = super.saveBefore(defLoginLogSaveVO);
        DefUser user;
        if (defLoginLog.getUserId() != null) {
            user = this.defUserManager.getByIdCache(defLoginLog.getUserId());
        } else if (StrUtil.isNotEmpty(defLoginLogSaveVO.getMobile())) {
            user = this.defUserManager.getUserByMobile(defLoginLogSaveVO.getMobile());
        } else {
            user = this.defUserManager.getUserByUsername(defLoginLog.getUsername());
        }

        defLoginLog.setLocation(resolveIpLocation(defLoginLogSaveVO.getRequestIp()));
        defLoginLog.setLoginDate(DateUtils.formatAsDate(LocalDateTime.now()));

        UserAgent userAgent = UserAgentUtil.parse(defLoginLog.getUa());
        Browser browser = userAgent.getBrowser();
        OS os = userAgent.getOs();
        String browserVersion = userAgent.getVersion();
        if (browser != null) {
            defLoginLog.setBrowser(simplifyBrowser(browser.getName()));
        }
        if (browserVersion != null) {
            defLoginLog.setBrowserVersion(browserVersion);
        }
        if (os != null) {
            defLoginLog.setOperatingSystem(simplifyOperatingSystem(os.getName()));
        }
        if (user != null) {
            defLoginLog.setUsername(user.getUsername()).setUserId(user.getId()).setNickName(user.getNickName())
                    .setCreatedBy(user.getId());
        }
        return defLoginLog;
    }

    private String resolveIpLocation(String requestIp) {
        if (StrUtil.isBlank(requestIp) || isLocalHostIp(requestIp)) {
            return "";
        }
        try {
            return AddressUtil.getRegion(requestIp);
        } catch (Exception e) {
            log.warn("解析ip失败 requestIp={}", requestIp, e);
            return "";
        }
    }

    /**
     * 判断是否为本地IP地址的方法
     */
    private boolean isLocalHostIp(String ipAddress) {
        try {
            InetAddress inetAddress = InetAddress.getByName(ipAddress);
            return inetAddress.isLoopbackAddress();
        } catch (UnknownHostException e) {
            // 处理异常情况，如果无法解析IP地址，则不视为本地地址
            return false;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean clearLog(LocalDateTime clearBeforeTime, Integer clearBeforeNum) {
        return superManager.clearLog(clearBeforeTime, clearBeforeNum) > 0;
    }

    @Override
    public SelfHistory findSelfHistory(Long tenantId, Long userId, Integer days, Integer limit) {
        LocalDateTime since = LocalDateTime.now().minusDays(clamp(days, DEFAULT_DAYS, MAX_DAYS));

        // 过滤与排序用 created_time：login_date 由 DateUtils.formatAsDate 写入，只有 yyyy-MM-dd，
        // 排不出同一天内的先后
        LbQueryWrap<DefLoginLog> wrap = Wraps.<DefLoginLog>lbQ()
                .eq(DefLoginLog::getTenantId, tenantId)
                .eq(DefLoginLog::getUserId, userId)
                .ge(DefLoginLog::getCreatedTime, since)
                .orderByDesc(DefLoginLog::getCreatedTime);

        // 一次分页查询同时拿到窗口内真实总数与截断后的清单，避免 count 与 list 之间产生不一致
        IPage<DefLoginLog> page = superManager.page(new Page<>(1, clamp(limit, DEFAULT_LIMIT, MAX_LIMIT)), wrap);
        return new SelfHistory(since, page);
    }

    private static int clamp(Integer value, int fallback, int max) {
        if (value == null || value < 1) {
            return fallback;
        }
        return Math.min(value, max);
    }
}
