package com.mqttsnet.basic.plugin;

import com.mqttsnet.thinglinks.open.exp.client.PluginConfig;

/**
 * @author xiaonannet
 */
public class PluginConfigImpl implements PluginConfig {
    @Override
    public String getProperty(String pluginId, String key, String defaultValue) {
        return pluginId + " --->>> " + key;
    }

}
