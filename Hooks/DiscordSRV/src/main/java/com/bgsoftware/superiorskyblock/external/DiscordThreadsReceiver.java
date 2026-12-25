package com.bgsoftware.superiorskyblock.external;

import com.bgsoftware.superiorskyblock.core.logging.Log;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.session.ShutdownEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.requests.CloseCode;
import net.dv8tion.jda.api.requests.GatewayIntent;

/**
 * Receives the messages that are sent in private threads.
 * The connection of DiscordSRV uses an old version of the Discord gateway which doesn't send anything about threads,
 * therefore the same bot is connected again with a modern version of JDA.
 */
class DiscordThreadsReceiver extends ListenerAdapter {

    private final MessageHandler messageHandler;
    private final JDA jda;

    DiscordThreadsReceiver(String token, MessageHandler messageHandler) {
        this.messageHandler = messageHandler;
        this.jda = JDABuilder.createLight(token.startsWith("Bot ") ? token.substring(4) : token,
                        GatewayIntent.GUILD_MESSAGES, GatewayIntent.MESSAGE_CONTENT)
                .setEnableShutdownHook(false)
                .addEventListeners(this)
                .build();
    }

    void stop() {
        this.jda.shutdownNow();
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent e) {
        // Messages of bots include the ones we send from the game.
        if (e.getChannelType() != ChannelType.GUILD_PRIVATE_THREAD || e.getAuthor().isBot() ||
                e.isWebhookMessage() || e.getMessage().getType().isSystem())
            return;

        StringBuilder message = new StringBuilder(e.getMessage().getContentDisplay());
        for (Message.Attachment attachment : e.getMessage().getAttachments())
            message.append(" [").append(attachment.getFileName()).append("]");

        String content = message.toString().trim();
        if (content.isEmpty())
            return;

        Member member = e.getMember();
        this.messageHandler.handle(e.getChannel().getId(), e.getAuthor().getId(),
                member == null ? e.getAuthor().getEffectiveName() : member.getEffectiveName(), content);
    }

    @Override
    public void onShutdown(ShutdownEvent e) {
        if (e.getCloseCode() == CloseCode.DISALLOWED_INTENTS) {
            Log.warn("Messages from Discord will not be sent to island team chats. " +
                    "Enable the Message Content intent of the bot in Discord's developer portal.");
        }
    }

    interface MessageHandler {

        void handle(String channelId, String authorId, String authorName, String message);

    }

}
