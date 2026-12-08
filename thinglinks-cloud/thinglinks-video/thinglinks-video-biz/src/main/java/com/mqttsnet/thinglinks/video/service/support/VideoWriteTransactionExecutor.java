package com.mqttsnet.thinglinks.video.service.support;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.function.Supplier;

/**
 * Video 写操作的独立事务代理边界。
 *
 * <p>调用方先在无事务状态下获取分布式锁，再通过本 bean 执行业务回调；本方法返回时
 * REQUIRED 事务已经提交，调用方随后才释放锁。该类不依赖任何领域 service，避免循环依赖。</p>
 */
@Component
@DS(DsConstant.BASE_TENANT)
public class VideoWriteTransactionExecutor {

    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    public <T> T required(Supplier<T> callback) {
        return callback.get();
    }
}
