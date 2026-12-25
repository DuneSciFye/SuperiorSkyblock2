package com.bgsoftware.superiorskyblock.config.section;

import com.bgsoftware.superiorskyblock.api.config.SettingsManager;
import com.bgsoftware.superiorskyblock.config.SettingsContainerHolder;

import java.util.Map;

public class DiscordThreadsSection extends SettingsContainerHolder implements SettingsManager.DiscordThreads {

    @Override
    public boolean isEnabled() {
        return getContainer().discordThreadsEnabled;
    }

    @Override
    public String getChannel() {
        return getContainer().discordThreadsChannel;
    }

    @Override
    public Map<String, String> getAlerts() {
        return getContainer().discordThreadsAlerts;
    }

}
