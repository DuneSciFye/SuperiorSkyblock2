package com.bgsoftware.superiorskyblock.external;

import com.bgsoftware.common.annotations.Nullable;
import com.bgsoftware.superiorskyblock.SuperiorSkyblockPlugin;
import com.bgsoftware.superiorskyblock.api.events.IslandBanEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandBankDepositEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandBankWithdrawEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandBiomeChangeEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandChangeDescriptionEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandChangePlayerPrivilegeEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandChangeRolePrivilegeEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandChatEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandCloseEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandCoopPlayerEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandCreateEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandCreateWarpEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandDeleteWarpEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandDisableFlagEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandDisbandEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandEnableFlagEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandInviteEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandJoinEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandKickEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandOpenEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandQuitEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandRateEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandRenameEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandTransferEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandUnbanEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandUncoopPlayerEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandUnlockWorldEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandUpgradeEvent;
import com.bgsoftware.superiorskyblock.api.events.IslandWorldResetEvent;
import com.bgsoftware.superiorskyblock.api.events.MissionCompleteEvent;
import com.bgsoftware.superiorskyblock.api.events.PlayerChangeRoleEvent;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.island.bank.IslandBank;
import com.bgsoftware.superiorskyblock.api.persistence.PersistentDataType;
import com.bgsoftware.superiorskyblock.api.upgrades.Upgrade;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import com.bgsoftware.superiorskyblock.core.formatting.Formatters;
import com.bgsoftware.superiorskyblock.core.logging.Log;
import com.bgsoftware.superiorskyblock.core.messages.Message;
import com.bgsoftware.superiorskyblock.core.threads.BukkitExecutor;
import com.bgsoftware.superiorskyblock.island.IslandChat;
import com.bgsoftware.superiorskyblock.player.chat.ChatStates;
import github.scarsz.discordsrv.DiscordSRV;
import github.scarsz.discordsrv.api.ListenerPriority;
import github.scarsz.discordsrv.api.Subscribe;
import github.scarsz.discordsrv.api.events.AccountLinkedEvent;
import github.scarsz.discordsrv.api.events.AccountUnlinkedEvent;
import github.scarsz.discordsrv.api.events.DeathMessagePreProcessEvent;
import github.scarsz.discordsrv.api.events.GameChatMessagePreProcessEvent;
import github.scarsz.discordsrv.dependencies.jda.api.JDA;
import github.scarsz.discordsrv.dependencies.jda.api.entities.TextChannel;
import github.scarsz.discordsrv.util.DiscordUtil;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * Gives every island a private Discord thread, which is connected to the island's team chat.
 * <p>
 * All the Discord work and the mutable state below are confined to a single worker thread.
 */
public class DiscordSRVHook {

    private static final String THREAD_ID_KEY = "discord-thread-id";

    // API events are fired before the change is applied, therefore we wait before looking at the island's state.
    private static final long STATE_CHANGE_DELAY_MILLIS = 3000L;
    private static final long RETRY_DELAY_MILLIS = 30000L;
    private static final long CREATE_FAILURE_DELAY_MILLIS = 300000L;
    private static final int MAX_ATTEMPTS = 10;
    // Permissions are usually changed many at once.
    private static final long PERMISSIONS_ALERT_COOLDOWN_TICKS = 1200L;

    private static final int MAX_PENDING_MESSAGES = 50;
    private static final int MAX_MESSAGE_LENGTH = 2000;
    private static final int MAX_INGAME_MESSAGE_LENGTH = 256;
    private static final int MAX_THREAD_NAME_LENGTH = 100;

    // InteractiveChat wraps parts of the message with markers, which are only removed for in-game players.
    private static final Pattern INTERACTIVE_CHAT_MARKER = Pattern.compile("<(?:cmd|chat)=[0-9a-f-]{36}(?::(.*?):)?>");

    @Nullable
    private static DiscordSRVHook instance;

    private final SuperiorSkyblockPlugin plugin;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "SuperiorSkyblock Discord Threads");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<UUID, String> threadIds = new HashMap<>();
    private final Map<UUID, Deque<PendingMessage>> pendingMessages = new HashMap<>();
    private final Set<UUID> scheduledFlushes = new HashSet<>();
    private final Set<String> recentAlerts = ConcurrentHashMap.newKeySet();
    private long nextCreateAttempt = 0L;

    // Island uuids by their thread id. Null until the threads of all the islands were loaded.
    @Nullable
    private Map<String, UUID> islandsByThread;
    @Nullable
    private DiscordThreadsReceiver receiver;

    public static void register(SuperiorSkyblockPlugin plugin) {
        // Reloading the plugin unregisters Bukkit listeners, but not DiscordSRV ones.
        if (instance == null) {
            instance = new DiscordSRVHook(plugin);
            DiscordSRV.api.subscribe(instance.new DiscordListener());
        }

        Bukkit.getPluginManager().registerEvents(instance.new IslandsListener(), plugin);
        Bukkit.getPluginManager().registerEvents(instance.new AlertsListener(), plugin);

        instance.schedule(instance::updateReceiver, 0L);
    }

    private DiscordSRVHook(SuperiorSkyblockPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean isEnabled() {
        return plugin.getSettings().getDiscordThreads().isEnabled();
    }

    /* TASKS */

    private void schedule(DiscordTask task, long delayMillis) {
        schedule(task, delayMillis, 1, null);
    }

    private void schedule(DiscordTask task, long delayMillis, int attempt, @Nullable Runnable onFinish) {
        worker.schedule(() -> {
            boolean finished = true;
            try {
                task.run();
            } catch (DiscordThreadsClient.RateLimitedException error) {
                finished = false;
                schedule(task, error.getRetryAfterMillis(), attempt, onFinish);
            } catch (DiscordThreadsClient.ResponseException error) {
                Log.warn("Discord rejected a request for an island thread: ", error.getMessage());
            } catch (IOException error) {
                if (attempt < MAX_ATTEMPTS) {
                    finished = false;
                    schedule(task, RETRY_DELAY_MILLIS, attempt + 1, onFinish);
                } else {
                    Log.warn("Couldn't reach Discord for an island thread: ", error.getMessage());
                }
            } catch (Throwable error) {
                Log.error(error, "An unexpected error occurred while handling an island Discord thread:");
            }

            if (finished && onFinish != null)
                onFinish.run();
        }, delayMillis, TimeUnit.MILLISECONDS);
    }

    private static DiscordThreadsClient getClient() throws IOException {
        return new DiscordThreadsClient(getJDA());
    }

    private static JDA getJDA() throws IOException {
        JDA jda = DiscordUtil.getJda();
        if (!DiscordSRV.isReady || jda == null)
            throw new IOException("DiscordSRV is not connected to Discord.");
        return jda;
    }

    /* RECEIVER */

    /**
     * Start or stop listening to messages from Discord, depending on the settings.
     */
    private void updateReceiver() throws IOException {
        if (!isEnabled()) {
            stopReceiver();
            return;
        }

        if (receiver != null)
            return;

        String token = getJDA().getToken();

        try {
            receiver = new DiscordThreadsReceiver(token, (channelId, authorId, authorName, message) ->
                    schedule(() -> handleDiscordMessage(channelId, authorId, authorName, message), 0L));
        } catch (RuntimeException error) {
            // JDA logs in when it is created, and throws its own exceptions when Discord is not reachable.
            throw new IOException("Couldn't log in to receive messages: " + error.getMessage(), error);
        } catch (LinkageError error) {
            // Servers older than 1.16.5 do not download the libraries of plugins.
            Log.warn("Messages from Discord will not be sent to island team chats, JDA is not available: ", error);
        }
    }

    private void stopReceiver() {
        if (receiver != null) {
            receiver.stop();
            receiver = null;
        }
    }

    private void handleDiscordMessage(String channelId, String authorId, String authorName, String message) throws IOException {
        if (!isEnabled())
            return;

        if (islandsByThread == null) {
            islandsByThread = new HashMap<>();
            for (Island island : plugin.getGrid().getIslands()) {
                String threadId = getThreadId(island);
                if (threadId != null)
                    islandsByThread.put(threadId, island.getUniqueId());
            }
        }

        UUID islandUUID = islandsByThread.get(channelId);
        Island island = islandUUID == null ? null : plugin.getGrid().getIslandByUUID(islandUUID);
        if (island == null)
            return;

        UUID linkedUUID = DiscordSRV.getPlugin().getAccountLinkManager().getUuidBypassCache(authorId);
        String senderName = linkedUUID == null ? authorName : plugin.getPlayers().getSuperiorPlayer(linkedUUID).getName();

        BukkitExecutor.sync(() -> IslandChat.sendTeamChat(island, "Discord", cleanDiscordText(senderName), cleanDiscordText(message)));
    }

    private static String cleanDiscordText(String text) {
        // Discord users must not be able to use colors or to fake other messages with new lines.
        return truncate(text.replace(ChatColor.COLOR_CHAR, '&').replaceAll("\\s+", " "), MAX_INGAME_MESSAGE_LENGTH);
    }

    /* THREADS */

    @Nullable
    private String getThreadId(Island island) {
        // A null value means the thread was deleted, and the persistent data may still hold its old id.
        if (threadIds.containsKey(island.getUniqueId()) || island.isPersistentDataContainerEmpty())
            return threadIds.get(island.getUniqueId());

        String threadId = island.getPersistentDataContainer().getOrDefault(THREAD_ID_KEY, PersistentDataType.STRING, null);
        if (threadId != null)
            threadIds.put(island.getUniqueId(), threadId);

        return threadId;
    }

    /**
     * Get the thread of the island, or create it with all the linked members if it doesn't exist.
     *
     * @return null if there is no thread and it cannot be created now.
     */
    @Nullable
    private String getOrCreateThread(DiscordThreadsClient client, Island island) throws IOException {
        String threadId = getThreadId(island);
        if (threadId != null)
            return threadId;

        // Do not flood Discord with requests when the channel or its permissions are not configured correctly.
        if (System.currentTimeMillis() < nextCreateAttempt)
            return null;

        String channelId = plugin.getSettings().getDiscordThreads().getChannel();
        if (channelId == null || channelId.isEmpty()) {
            TextChannel mainChannel = DiscordSRV.getPlugin().getMainTextChannel();
            channelId = mainChannel == null ? null : mainChannel.getId();
        }

        if (channelId == null) {
            nextCreateAttempt = System.currentTimeMillis() + CREATE_FAILURE_DELAY_MILLIS;
            Log.warnFromFile("config.yml", "Cannot create island threads, no valid channel was found for discord-threads.");
            return null;
        }

        try {
            threadId = client.createPrivateThread(channelId, getThreadName(island));
        } catch (DiscordThreadsClient.ResponseException error) {
            nextCreateAttempt = System.currentTimeMillis() + CREATE_FAILURE_DELAY_MILLIS;
            throw error;
        }

        setThreadId(island, threadId);

        for (SuperiorPlayer islandMember : island.getIslandMembers(true)) {
            UUID memberUUID = islandMember.getUniqueId();
            schedule(() -> syncMember(island, memberUUID), 0L);
        }

        return threadId;
    }

    private void setThreadId(Island island, @Nullable String threadId) {
        String oldThreadId = threadIds.put(island.getUniqueId(), threadId);

        if (islandsByThread != null) {
            islandsByThread.remove(oldThreadId);
            if (threadId != null)
                islandsByThread.put(threadId, island.getUniqueId());
        }

        BukkitExecutor.ensureMain(() -> {
            if (threadId == null) {
                island.getPersistentDataContainer().remove(THREAD_ID_KEY);
            } else {
                island.getPersistentDataContainer().put(THREAD_ID_KEY, PersistentDataType.STRING, threadId);
            }
            island.savePersistentDataContainer();
        });
    }

    private static String getThreadName(Island island) {
        String islandName = ChatColor.stripColor(island.getName());
        String threadName = islandName == null || islandName.trim().isEmpty() ?
                island.getOwner().getName() + "'s Island" : islandName;
        return truncate(threadName, MAX_THREAD_NAME_LENGTH);
    }

    private boolean isActive(Island island) {
        return plugin.getGrid().getIslandByUUID(island.getUniqueId()) != null;
    }

    /**
     * Make the player's access to the thread match his current membership in the island.
     * Looking at the current state makes it safe for tasks to be delayed or executed in a different order.
     */
    private void syncMember(Island island, UUID playerUUID) throws IOException {
        if (!isEnabled() || !isActive(island))
            return;

        DiscordThreadsClient client = getClient();
        SuperiorPlayer superiorPlayer = plugin.getPlayers().getSuperiorPlayer(playerUUID);
        boolean member = island.isMember(superiorPlayer);

        String threadId = member ? getOrCreateThread(client, island) : getThreadId(island);
        String discordId = getDiscordId(playerUUID);
        if (threadId == null || discordId == null)
            return;

        if (member) {
            client.addMember(threadId, discordId);
        } else {
            client.removeMember(threadId, discordId);
        }
    }

    /**
     * Sync a player who was just added to an island, and remind him to link his account if he didn't do so.
     */
    private void handleNewMember(Island island, UUID playerUUID) throws IOException {
        syncMember(island, playerUUID);

        if (!isEnabled() || !isActive(island) || getDiscordId(playerUUID) != null)
            return;

        SuperiorPlayer superiorPlayer = plugin.getPlayers().getSuperiorPlayer(playerUUID);
        if (island.isMember(superiorPlayer))
            BukkitExecutor.sync(() -> Message.DISCORD_LINK_REMINDER.send(superiorPlayer));
    }

    @Nullable
    private static String getDiscordId(UUID playerUUID) throws IOException {
        if (DiscordSRV.getPlugin().getAccountLinkManager() == null)
            throw new IOException("DiscordSRV didn't load the linked accounts yet.");
        return DiscordSRV.getPlugin().getAccountLinkManager().getDiscordIdBypassCache(playerUUID);
    }

    private void closeThread(Island island, @Nullable String alert, AtomicBoolean alertSent) throws IOException {
        // The island may still exist if the disband was aborted after the event was fired.
        if (isActive(island))
            return;

        String threadId = getThreadId(island);
        if (threadId != null) {
            DiscordThreadsClient client = getClient();
            // Closing the thread may be tried again, which shouldn't send the alert again.
            if (!alertSent.get()) {
                try {
                    client.sendMessage(threadId, alert);
                } catch (DiscordThreadsClient.ResponseException error) {
                    if (!error.isUnknownChannel())
                        throw error;
                }
                alertSent.set(true);
            }
            client.closeThread(threadId);
        }

        threadIds.remove(island.getUniqueId());
        if (islandsByThread != null)
            islandsByThread.remove(threadId);
        pendingMessages.remove(island.getUniqueId());
    }

    /* MESSAGES */

    private void queueMessage(Island island, String line) {
        queueMessage(island, line, true);
    }

    /**
     * @param createThread Whether the message is worth creating the thread again if it was deleted on Discord.
     */
    private void queueMessage(Island island, String line, boolean createThread) {
        Deque<PendingMessage> messages = pendingMessages.computeIfAbsent(island.getUniqueId(), uuid -> new ArrayDeque<>());

        if (messages.size() >= MAX_PENDING_MESSAGES)
            messages.poll();

        messages.add(new PendingMessage(line, createThread));

        scheduleFlush(island);
    }

    private void scheduleFlush(Island island) {
        // Messages sent while a flush is waiting for a rate limit are sent together by it.
        if (scheduledFlushes.add(island.getUniqueId())) {
            schedule(() -> flushMessages(island), 0L, 1, () -> {
                scheduledFlushes.remove(island.getUniqueId());
                pendingMessages.remove(island.getUniqueId());
            });
        }
    }

    private void flushMessages(Island island) throws IOException {
        Deque<PendingMessage> messages = pendingMessages.get(island.getUniqueId());

        while (messages != null && !messages.isEmpty() && isActive(island)) {
            DiscordThreadsClient client = getClient();
            String threadId = getOrCreateThread(client, island);

            if (threadId == null)
                return;

            StringBuilder content = new StringBuilder();
            int linesCount = 0;
            for (PendingMessage message : messages) {
                String line = message.line;
                if (linesCount > 0) {
                    if (content.length() + 1 + line.length() > MAX_MESSAGE_LENGTH)
                        break;
                    content.append('\n');
                }
                content.append(line);
                ++linesCount;
            }

            try {
                client.sendMessage(threadId, content.toString());
            } catch (DiscordThreadsClient.ResponseException error) {
                if (!error.isUnknownChannel())
                    throw error;
                // The thread was deleted on Discord. The next iteration creates a new one, if there are messages for it.
                setThreadId(island, null);
                messages.removeIf(message -> !message.createThread);
                continue;
            }

            for (int i = 0; i < linesCount; ++i)
                messages.poll();
        }
    }

    private static String formatMessage(SuperiorPlayer superiorPlayer, String message) {
        String cleanMessage = ChatColor.stripColor(INTERACTIVE_CHAT_MARKER.matcher(message).replaceAll("$1"));
        return truncate("**" + DiscordUtil.escapeMarkdown(superiorPlayer.getName()) + "**: " + cleanMessage, MAX_MESSAGE_LENGTH);
    }

    /* ALERTS */

    private void sendAlert(Island island, String alertName, @Nullable SuperiorPlayer superiorPlayer,
                           @Nullable SuperiorPlayer targetPlayer, @Nullable String value) {
        sendAlert(island, alertName, superiorPlayer, targetPlayer, value, 1L, () -> true);
    }

    /**
     * @param cooldownTicks The time in which the same alert is not sent again to the island.
     * @param condition     Checked in the next tick, to find out whether the change was really done.
     */
    private void sendAlert(Island island, String alertName, @Nullable SuperiorPlayer superiorPlayer,
                           @Nullable SuperiorPlayer targetPlayer, @Nullable String value,
                           long cooldownTicks, BooleanSupplier condition) {
        String alert = formatAlert(alertName, superiorPlayer, targetPlayer, value);
        if (alert == null)
            return;

        // Some actions fire their event more than once, sometimes with a different player. For example, upgrades
        // execute an admin command from the console. Only the first one, which is done by the player, is sent.
        String alertId = island.getUniqueId() + alertName + value +
                (targetPlayer == null ? "" : targetPlayer.getUniqueId()) +
                (cooldownTicks <= 1L || superiorPlayer == null ? "" : superiorPlayer.getUniqueId());
        if (!recentAlerts.add(alertId))
            return;

        BukkitExecutor.sync(() -> recentAlerts.remove(alertId), cooldownTicks);
        BukkitExecutor.sync(() -> {
            if (condition.getAsBoolean())
                schedule(() -> queueAlert(island, alert), 0L);
        }, 1L);
    }

    private void queueAlert(Island island, String alert) {
        // Admins can change all the islands at once, which must not create threads for islands that are not used.
        if (getThreadId(island) != null || island.getIslandMembers(true).stream().anyMatch(SuperiorPlayer::isOnline))
            queueMessage(island, alert);
    }

    @Nullable
    private String formatAlert(String alertName, @Nullable SuperiorPlayer superiorPlayer,
                               @Nullable SuperiorPlayer targetPlayer, @Nullable String value) {
        String alert = isEnabled() ? plugin.getSettings().getDiscordThreads().getAlerts().get(alertName) : null;
        if (alert == null)
            return null;

        return truncate(alert
                .replace("{player}", superiorPlayer == null ? "Console" : escapeAlertValue(superiorPlayer.getName()))
                .replace("{target}", targetPlayer == null ? "" : escapeAlertValue(targetPlayer.getName()))
                .replace("{value}", value == null ? "" : escapeAlertValue(value)), MAX_MESSAGE_LENGTH);
    }

    private static String escapeAlertValue(String value) {
        return DiscordUtil.escapeMarkdown(ChatColor.stripColor(Formatters.COLOR_FORMATTER.format(value)).replaceAll("\\s+", " "));
    }

    private static String formatName(String name) {
        return Formatters.CAPITALIZED_FORMATTER.format(name.replace('-', '_'));
    }

    private static String truncate(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }

    private interface DiscordTask {

        void run() throws IOException;

    }

    private class IslandsListener implements Listener {

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandCreate(IslandCreateEvent e) {
            onNewMember(e.getIsland(), e.getPlayer());

            Island island = e.getIsland();
            String alert = formatAlert("create", e.getPlayer(), null, null);
            if (alert != null)
                schedule(() -> queueAlert(island, alert), STATE_CHANGE_DELAY_MILLIS);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandJoin(IslandJoinEvent e) {
            onNewMember(e.getIsland(), e.getPlayer());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandQuit(IslandQuitEvent e) {
            onMemberRemove(e.getIsland(), e.getPlayer());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandKick(IslandKickEvent e) {
            onMemberRemove(e.getIsland(), e.getTarget());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandDisband(IslandDisbandEvent e) {
            Island island = e.getIsland();
            String alert = formatAlert("disband", e.getPlayer(), null, null);
            AtomicBoolean alertSent = new AtomicBoolean(alert == null);
            if (isEnabled())
                schedule(() -> closeThread(island, alert, alertSent), STATE_CHANGE_DELAY_MILLIS);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandChat(IslandChatEvent e) {
            if (!isEnabled() || e.getChatState() != ChatStates.TEAM_CHAT)
                return;

            Island island = e.getIsland();
            String line = formatMessage(e.getPlayer(), e.getMessage());
            schedule(() -> queueMessage(island, line), 0L);
        }

        @EventHandler
        public void onPluginDisable(PluginDisableEvent e) {
            if (e.getPlugin() != plugin)
                return;

            try {
                // Classes of the plugin cannot be loaded after it was disabled, therefore we wait for it to stop.
                worker.submit(DiscordSRVHook.this::stopReceiver).get(3, TimeUnit.SECONDS);
            } catch (Exception error) {
                Log.error(error, "An unexpected error occurred while disconnecting from Discord:");
            }
        }

        private void onNewMember(Island island, SuperiorPlayer superiorPlayer) {
            UUID playerUUID = superiorPlayer.getUniqueId();
            if (isEnabled())
                schedule(() -> handleNewMember(island, playerUUID), STATE_CHANGE_DELAY_MILLIS);
        }

        private void onMemberRemove(Island island, SuperiorPlayer superiorPlayer) {
            UUID playerUUID = superiorPlayer.getUniqueId();
            if (isEnabled())
                schedule(() -> syncMember(island, playerUUID), STATE_CHANGE_DELAY_MILLIS);
        }

    }

    private static class PendingMessage {

        private final String line;
        private final boolean createThread;

        PendingMessage(String line, boolean createThread) {
            this.line = line;
            this.createThread = createThread;
        }

    }

    /**
     * Reports changes of islands to their threads.
     */
    private class AlertsListener implements Listener {

        private final Set<UUID> joiningPlayers = ConcurrentHashMap.newKeySet();

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandBan(IslandBanEvent e) {
            sendAlert(e.getIsland(), "ban", e.getPlayer(), e.getTarget(), null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandUnban(IslandUnbanEvent e) {
            sendAlert(e.getIsland(), "unban", e.getPlayer(), e.getUnbannedPlayer(), null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandInvite(IslandInviteEvent e) {
            sendAlert(e.getIsland(), "invite", e.getPlayer(), e.getTarget(), null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandCoopPlayer(IslandCoopPlayerEvent e) {
            sendAlert(e.getIsland(), "coop", e.getPlayer(), e.getTarget(), null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandChangeDescription(IslandChangeDescriptionEvent e) {
            sendAlert(e.getIsland(), "description", e.getPlayer(), null, null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandBiomeChange(IslandBiomeChangeEvent e) {
            sendAlert(e.getIsland(), "biome", e.getPlayer(), null, formatName(e.getBiome().name()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandOpen(IslandOpenEvent e) {
            sendAlert(e.getIsland(), "open", e.getPlayer(), null, null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandClose(IslandCloseEvent e) {
            sendAlert(e.getIsland(), "close", e.getPlayer(), null, null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandCreateWarp(IslandCreateWarpEvent e) {
            sendAlert(e.getIsland(), "create-warp", e.getPlayer(), null, e.getWarpName());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandDeleteWarp(IslandDeleteWarpEvent e) {
            sendAlert(e.getIsland(), "delete-warp", e.getPlayer(), null, e.getIslandWarp().getName());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandEnableFlag(IslandEnableFlagEvent e) {
            sendAlert(e.getIsland(), "enable-flag", e.getPlayer(), null, formatName(e.getIslandFlag().getName()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandDisableFlag(IslandDisableFlagEvent e) {
            sendAlert(e.getIsland(), "disable-flag", e.getPlayer(), null, formatName(e.getIslandFlag().getName()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandUnlockWorld(IslandUnlockWorldEvent e) {
            sendAlert(e.getIsland(), "unlock-world", null, null, formatName(e.getDimension().getName()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandWorldReset(IslandWorldResetEvent e) {
            sendAlert(e.getIsland(), "reset-world", e.getPlayer(), null, formatName(e.getDimension().getName()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandTransfer(IslandTransferEvent e) {
            sendAlert(e.getIsland(), "transfer", e.getOldOwner(), e.getNewOwner(), null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandJoin(IslandJoinEvent e) {
            sendAlert(e.getIsland(), "join", e.getPlayer(), null, null);

            UUID playerUUID = e.getPlayer().getUniqueId();
            joiningPlayers.add(playerUUID);
            BukkitExecutor.sync(() -> joiningPlayers.remove(playerUUID), 1L);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandQuit(IslandQuitEvent e) {
            sendAlert(e.getIsland(), "quit", e.getPlayer(), null, null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandKick(IslandKickEvent e) {
            sendAlert(e.getIsland(), "kick", e.getPlayer(), e.getTarget(), null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandUncoopPlayer(IslandUncoopPlayerEvent e) {
            // Co-op members are also removed every time they leave the server.
            if (e.getUncoopReason() == IslandUncoopPlayerEvent.UncoopReason.PLAYER)
                sendAlert(e.getIsland(), "uncoop", e.getPlayer(), e.getTarget(), null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onPlayerChangeRole(PlayerChangeRoleEvent e) {
            SuperiorPlayer superiorPlayer = e.getPlayer();
            Island island = superiorPlayer.getIsland();
            // The event is also fired when players join an island, which has its own alert.
            if (island != null && !joiningPlayers.contains(superiorPlayer.getUniqueId()))
                sendAlert(island, "role-change", null, superiorPlayer, e.getNewRole().getDisplayName());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandChangeRolePrivilege(IslandChangeRolePrivilegeEvent e) {
            sendAlert(e.getIsland(), "role-permission", e.getPlayer(), null, e.getPlayerRole().getDisplayName(),
                    PERMISSIONS_ALERT_COOLDOWN_TICKS, () -> true);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandChangePlayerPrivilege(IslandChangePlayerPrivilegeEvent e) {
            sendAlert(e.getIsland(), "player-permission", e.getPlayer(), e.getPrivilegedPlayer(), null,
                    PERMISSIONS_ALERT_COOLDOWN_TICKS, () -> true);
        }

        // The following events are fired before checking whether the change can be done.

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandRename(IslandRenameEvent e) {
            Island island = e.getIsland();
            String oldName = island.getRawName();
            sendAlert(island, "rename", e.getPlayer(), null, e.getIslandName(), 1L,
                    () -> !oldName.equals(island.getRawName()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandUpgrade(IslandUpgradeEvent e) {
            Island island = e.getIsland();
            Upgrade upgrade = e.getUpgrade();
            int oldLevel = island.getUpgradeLevel(upgrade).getLevel();
            // The level is changed by the commands of the upgrade, therefore the new level is only known afterwards.
            sendAlert(island, "upgrade", e.getPlayer(), null, formatName(upgrade.getName()), 1L,
                    () -> oldLevel != island.getUpgradeLevel(upgrade).getLevel());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandBankDeposit(IslandBankDepositEvent e) {
            IslandBank islandBank = e.getIsland().getIslandBank();
            BigDecimal oldBalance = islandBank.getBalance();
            sendAlert(e.getIsland(), "bank-deposit", e.getPlayer(), null, Formatters.NUMBER_FORMATTER.format(e.getAmount()), 1L,
                    () -> islandBank.getBalance().compareTo(oldBalance) > 0);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandBankWithdraw(IslandBankWithdrawEvent e) {
            IslandBank islandBank = e.getIsland().getIslandBank();
            BigDecimal oldBalance = islandBank.getBalance();
            sendAlert(e.getIsland(), "bank-withdraw", e.getPlayer(), null, Formatters.NUMBER_FORMATTER.format(e.getAmount()), 1L,
                    () -> islandBank.getBalance().compareTo(oldBalance) < 0);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onMissionComplete(MissionCompleteEvent e) {
            if (e.getMissionsHolder() instanceof Island)
                sendAlert((Island) e.getMissionsHolder(), "mission", e.getPlayer(), null, formatName(e.getMission().getName()));
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onIslandRate(IslandRateEvent e) {
            if (e.getRating().getValue() > 0)
                sendAlert(e.getIsland(), "rate", e.getRatingPlayer(), null, String.valueOf(e.getRating().getValue()));
        }

    }

    public class DiscordListener {

        /**
         * With chat-signing-support, team chat only cancels Paper's chat event. DiscordSRV listens to the legacy
         * event, which isn't affected by it, and would send the message to the public channel.
         */
        @Subscribe
        public void onGameChat(GameChatMessagePreProcessEvent e) {
            if (!isEnabled() || e.getPlayer() == null)
                return;

            SuperiorPlayer superiorPlayer = plugin.getPlayers().getSuperiorPlayer(e.getPlayer());
            if (superiorPlayer.getChatState() == ChatStates.TEAM_CHAT && superiorPlayer.getIsland() != null)
                e.setCancelled(true);
        }

        /**
         * Move death messages from the public channel to the thread of the player's island.
         * Other plugins may change the death message, therefore we use the last priority.
         */
        @Subscribe(priority = ListenerPriority.MONITOR)
        public void onDeathMessage(DeathMessagePreProcessEvent e) {
            if (e.isCancelled() || e.getPlayer() == null || e.getDeathMessage() == null)
                return;

            SuperiorPlayer superiorPlayer = plugin.getPlayers().getSuperiorPlayer(e.getPlayer());
            String alert = formatAlert("death", superiorPlayer, null, e.getDeathMessage());
            if (alert == null)
                return;

            e.setCancelled(true);

            Island island = superiorPlayer.getIsland();
            if (island != null) {
                schedule(() -> {
                    // Unlike other alerts, deaths never create the thread.
                    if (getThreadId(island) != null)
                        queueMessage(island, alert, false);
                }, 0L);
            }
        }

        @Subscribe
        public void onAccountLink(AccountLinkedEvent e) {
            if (!isEnabled())
                return;

            UUID playerUUID = e.getPlayer().getUniqueId();
            for (Island island : plugin.getPlayers().getSuperiorPlayer(playerUUID).getIslands())
                schedule(() -> syncMember(island, playerUUID), STATE_CHANGE_DELAY_MILLIS);
        }

        @Subscribe
        public void onAccountUnlink(AccountUnlinkedEvent e) {
            if (!isEnabled())
                return;

            UUID playerUUID = e.getPlayer().getUniqueId();
            String discordId = e.getDiscordId();
            for (Island island : plugin.getPlayers().getSuperiorPlayer(playerUUID).getIslands()) {
                schedule(() -> {
                    String threadId = getThreadId(island);
                    // The account may have been linked again since the event was fired.
                    if (threadId != null && !discordId.equals(getDiscordId(playerUUID)))
                        getClient().removeMember(threadId, discordId);
                }, STATE_CHANGE_DELAY_MILLIS);
            }
        }

    }

}
