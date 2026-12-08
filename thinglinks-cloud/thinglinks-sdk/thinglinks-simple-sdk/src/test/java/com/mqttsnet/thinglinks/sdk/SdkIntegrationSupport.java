package com.mqttsnet.thinglinks.sdk;

import com.mqttsnet.thinglinks.sdkcore.client.OpenClient;
import org.junit.Before;

import static org.junit.Assume.assumeTrue;

/** Credentials for the explicitly configured SDK integration environment. */
public abstract class SdkIntegrationSupport {
    protected final String url = System.getenv("THINGLINKS_SDK_TEST_URL");
    protected final String appId = System.getenv("THINGLINKS_SDK_TEST_APP_ID");
    protected final String privateKey = System.getenv("THINGLINKS_SDK_TEST_PRIVATE_KEY");

    @Before
    public void requireIntegrationEnvironment() {
        assumeTrue("Configure an SDK test endpoint, app ID and private key",
                present(url) && present(appId) && present(privateKey));
    }

    protected OpenClient openClient() {
        String platformKey = System.getenv("THINGLINKS_SDK_TEST_PLATFORM_PUBLIC_KEY");
        assumeTrue("Configure the platform public key", present(platformKey));
        return new OpenClient(url, appId, privateKey, platformKey);
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }
}
