package com.mcaaiexpansion.ai;

import com.google.gson.JsonObject;

/**
 * A tool the villager's brain can call. run() is always called on the server thread. Return a short plain-text
 * result for the model; start it with "refused:" when the world or the policy says no.
 */
public interface Tool {
    String name();

    String description();

    /** JSON schema of the arguments (an "object" schema). */
    JsonObject parameters();

    String run(ToolContext ctx, JsonObject args);

    /** The wording built into the code (the prompt files may replace it). */
    default String builtInDescription() {
        return description();
    }

    default JsonObject builtInParameters() {
        return parameters();
    }
}
