package com.nextora.workspace.llm;

import java.net.URI;

/**
 * Test-support bridge only: creates the real DeepSeek adapter against a loopback fixture for the fake-provider
 * browser exit. It is not a Spring component and is never packaged into the application jar or image.
 */
public final class DeepSeekLoopbackBridge {

    private DeepSeekLoopbackBridge() {}

    public static TaskProvider forLoopback(String key, String model, URI origin) {
        return DeepSeekTaskProvider.forLoopback(key, model, new TaskTemplates(), origin);
    }
}
