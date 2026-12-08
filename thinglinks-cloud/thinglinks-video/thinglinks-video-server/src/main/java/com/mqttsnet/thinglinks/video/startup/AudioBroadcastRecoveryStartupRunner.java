package com.mqttsnet.thinglinks.video.startup;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Submits one bounded audio-broadcast recovery round after application startup. */
@Component
@RequiredArgsConstructor
public class AudioBroadcastRecoveryStartupRunner implements ApplicationRunner {

    private final AudioBroadcastReconciler reconciler;

    @Override
    public void run(ApplicationArguments args) {
        reconciler.trigger();
    }
}
