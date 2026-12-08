package com.mqttsnet.thinglinks.video.gb28181.session;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sip.Dialog;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按 CallId 持有 INVITE 建立起来的 SIP dialog。
 *
 * <p>JAIN-SIP 开启了 AutomaticDialogSupport：dialog 一旦存在，BYE
 * 必须经 {@link Dialog#sendRequest} 发出，自建 ClientTransaction 直接发 BYE 会被栈拒绝
 * （{@code Dialog is present and AutomaticDialogSupport is enabled}）。所以收到 INVITE
 * 的 2xx 时把 dialog 存下来，拆流时才有东西可用；否则 BYE 发不出去，设备会一直推流，
 * 而平台这边端口已经回收，下一路流取到同一端口就会串画面。
 *
 * <p>dialog 是 SIP 栈的进程内对象，不能序列化、不能跨进程共享：发出 INVITE 的副本必须
 * 由自己发 BYE。多副本部署时这与 1078 连接是同一类约束。
 *
 * <p>条目在 dialog 终止（{@code DialogTerminatedEvent}）和拆流时移除。
 */
@Slf4j
@Component
public class SipDialogRegistry {

    private final Map<String, Dialog> dialogs = new ConcurrentHashMap<>();

    /**
     * @param callId 原 INVITE 的 CallId，拆流时用它找回 dialog
     */
    public void register(String callId, Dialog dialog) {
        if (callId == null || dialog == null) {
            return;
        }
        dialogs.put(callId, dialog);
        log.debug("[SIP Dialog] 登记: callId={}, 当前持有={}", callId, dialogs.size());
    }

    /**
     * @return 没有登记过、或已被移除时返回 null，调用方需要自己兜底
     */
    public Dialog find(String callId) {
        return callId == null ? null : dialogs.get(callId);
    }

    public void remove(String callId) {
        if (callId == null) {
            return;
        }
        if (dialogs.remove(callId) != null) {
            log.debug("[SIP Dialog] 移除: callId={}, 当前持有={}", callId, dialogs.size());
        }
    }

    public int size() {
        return dialogs.size();
    }
}
