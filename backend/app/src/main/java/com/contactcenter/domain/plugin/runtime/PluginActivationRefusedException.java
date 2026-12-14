package com.contactcenter.domain.plugin.runtime;

/**
 * The plugin's OWN lifecycle callback ({@code onActivate}) threw - typically because its configuration is missing or
 * invalid. Distinct from the base {@link PluginActivationException} (package missing/corrupt/replaced, classloading,
 * storage): the tenant admin can fix this by correcting the plugin configuration. The message carries third-party
 * text and goes to server logs only - never to API clients.
 */
public class PluginActivationRefusedException extends PluginActivationException {

    public PluginActivationRefusedException(String message, Throwable cause) {
        super(message, cause);
    }
}
