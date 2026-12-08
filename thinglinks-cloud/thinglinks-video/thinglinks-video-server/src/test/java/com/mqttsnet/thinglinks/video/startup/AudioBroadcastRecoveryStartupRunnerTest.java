package com.mqttsnet.thinglinks.video.startup;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AudioBroadcastRecoveryStartupRunnerTest {

    @Test
    void startupSubmitsOneRecoveryRound() {
        AudioBroadcastReconciler reconciler = mock(AudioBroadcastReconciler.class);

        new AudioBroadcastRecoveryStartupRunner(reconciler).run(null);

        verify(reconciler).trigger();
    }
}
