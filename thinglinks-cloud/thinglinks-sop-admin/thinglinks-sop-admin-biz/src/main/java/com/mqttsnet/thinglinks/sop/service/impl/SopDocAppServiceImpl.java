package com.mqttsnet.thinglinks.sop.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.model.enumeration.BooleanEnum;
import com.mqttsnet.thinglinks.sop.entity.SopDocApp;
import com.mqttsnet.thinglinks.sop.manager.SopDocAppManager;
import com.mqttsnet.thinglinks.sop.manager.TornaClient;
import com.mqttsnet.thinglinks.sop.service.SopDocAppService;
import com.mqttsnet.thinglinks.sop.service.SopDocInfoService;
import com.mqttsnet.thinglinks.sop.vo.result.TornaModuleDTO;

/**
 * <p>
 * 业务实现类
 * 文档应用
 * </p>
 *
 * @author zuihou
 * @since 2025-05-07 10:52:47
 *
 */
@Slf4j
@RequiredArgsConstructor
@Service
@Transactional(readOnly = true)
public class SopDocAppServiceImpl extends SuperServiceImpl<SopDocAppManager, Long, SopDocApp> implements SopDocAppService {
    private final TornaClient tornaClient;
    private final SopDocInfoService sopDocInfoService;

    /**
     * 覆写父类 save,注意必须自己带上 @Transactional：
     * 类上是 @Transactional(readOnly = true),而 Spring 解析事务属性时按
     * "当前方法 → 当前类 → 父类方法" 的顺序找,覆写方法自身没有注解就会命中类上的只读事务,
     * 拿不到父类 SuperServiceImpl.save 上的 rollbackFor 设置。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public <SaveVO> SopDocApp save(SaveVO saveVO) {
        SopDocApp sopDocApp = super.saveBefore(saveVO);

        TornaModuleDTO tornaModuleDTO = tornaClient.execute("module.get", null, sopDocApp.getToken(), TornaModuleDTO.class);
        SopDocApp docApp = superManager.getOne(Wraps.<SopDocApp>lbQ().eq(SopDocApp::getToken, sopDocApp.getToken()));
        if (docApp == null) {
            docApp = new SopDocApp();
            docApp.setAppName(tornaModuleDTO.getName());
            docApp.setToken(sopDocApp.getToken());
            superManager.save(docApp);
        } else {
            docApp.setAppName(tornaModuleDTO.getName());
            superManager.updateById(docApp);
            sopDocApp.setId(docApp.getId());
        }
        // 同步文档
        sopDocInfoService.syncDocInfo(docApp, null);
        return sopDocApp;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SopDocApp changeToken(Long id, String token) {
        SopDocApp docApp = superManager.getById(id);
        ArgumentAssert.notNull(docApp, "文档应用不存在");

        if (StrUtil.equals(docApp.getToken(), token)) {
            return docApp;
        }

        // 一个 token 只能挂一个应用:落成两条后, save() 里按 token 查询会命中多条直接抛异常
        long count = superManager.count(Wraps.<SopDocApp>lbQ()
                .eq(SopDocApp::getToken, token)
                .ne(SopDocApp::getId, id));
        ArgumentAssert.isFalse(count > 0, "该token已被其他应用使用");

        // 先拿新 token 换模块信息:换不到就直接失败回滚,避免旧文档删完了却同步不到新文档
        TornaModuleDTO tornaModuleDTO = tornaClient.execute("module.get", null, token, TornaModuleDTO.class);

        // 应用已经指向另一个 Torna 模块,旧文档连同文档内容一起清掉
        sopDocInfoService.removeByDocAppId(id);

        docApp.setToken(token);
        docApp.setAppName(tornaModuleDTO.getName());
        // 文档清空后重新同步出来的接口都是未发布状态,应用的发布状态跟着回落,
        // 与 SopDocInfoServiceImpl.publish 里"应用下接口都未发布则应用也未发布"的规则保持一致
        docApp.setIsPublish(BooleanEnum.FALSE.getInteger());
        superManager.updateById(docApp);

        sopDocInfoService.syncDocInfo(docApp, null);
        return docApp;
    }


}


