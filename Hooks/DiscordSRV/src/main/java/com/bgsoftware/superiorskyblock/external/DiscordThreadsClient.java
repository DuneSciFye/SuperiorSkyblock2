package com.bgsoftware.superiorskyblock.external;

import com.bgsoftware.common.annotations.Nullable;
import github.scarsz.discordsrv.dependencies.jda.api.JDA;
import github.scarsz.discordsrv.dependencies.jda.api.utils.data.DataArray;
import github.scarsz.discordsrv.dependencies.jda.api.utils.data.DataObject;
import github.scarsz.discordsrv.dependencies.okhttp3.MediaType;
import github.scarsz.discordsrv.dependencies.okhttp3.Request;
import github.scarsz.discordsrv.dependencies.okhttp3.RequestBody;
import github.scarsz.discordsrv.dependencies.okhttp3.Response;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Blocking client for the thread endpoints of Discord, using the bot of DiscordSRV.
 * The JDA version that is shaded into DiscordSRV was released before threads, and doesn't support them.
 */
class DiscordThreadsClient {

    private static final String API_URL = "https://discord.com/api/v10/channels/";
    private static final String USER_AGENT = "DiscordBot (https://github.com/BG-Software-LLC/SuperiorSkyblock2, 1.0)";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private static final int PRIVATE_THREAD_TYPE = 12;
    private static final int AUTO_ARCHIVE_MINUTES = 10080;

    private static final int UNKNOWN_CHANNEL = 10003;
    private static final int MISSING_ACCESS = 50001;
    private static final int THREAD_ARCHIVED = 50083;

    private final JDA jda;

    DiscordThreadsClient(JDA jda) {
        this.jda = jda;
    }

    String createPrivateThread(String channelId, String name) throws IOException {
        return request("POST", channelId + "/threads", DataObject.empty()
                .put("name", name)
                .put("type", PRIVATE_THREAD_TYPE)
                .put("auto_archive_duration", AUTO_ARCHIVE_MINUTES)
                .put("invitable", false)).getString("id");
    }

    void sendMessage(String threadId, String content) throws IOException {
        // Players must not be able to mention anyone, especially @everyone, from the game.
        request("POST", threadId + "/messages", DataObject.empty()
                .put("content", content)
                .put("allowed_mentions", DataObject.empty().put("parse", DataArray.empty())));
    }

    void addMember(String threadId, String userId) throws IOException {
        updateMember("PUT", threadId, userId);
    }

    void removeMember(String threadId, String userId) throws IOException {
        updateMember("DELETE", threadId, userId);
    }

    void closeThread(String threadId) throws IOException {
        try {
            request("PATCH", threadId, DataObject.empty().put("archived", true).put("locked", true));
        } catch (ResponseException error) {
            if (!error.isUnknownChannel())
                throw error;
        }
    }

    private void updateMember(String method, String threadId, String userId) throws IOException {
        String path = threadId + "/thread-members/" + userId;
        try {
            try {
                request(method, path, null);
            } catch (ResponseException error) {
                if (error.code != THREAD_ARCHIVED)
                    throw error;
                // Members of archived threads cannot be changed.
                request("PATCH", threadId, DataObject.empty().put("archived", false));
                request(method, path, null);
            }
        } catch (ResponseException error) {
            // The thread was deleted, or the linked user is not in the Discord server or cannot see the channel.
            if (error.status != 404 && error.code != MISSING_ACCESS)
                throw error;
        }
    }

    private DataObject request(String method, String path, @Nullable DataObject body) throws IOException {
        String token = jda.getToken();

        RequestBody requestBody = body == null ? method.equals("PUT") ? RequestBody.create(null, new byte[0]) : null :
                RequestBody.create(JSON, body.toString().getBytes(StandardCharsets.UTF_8));

        Request request = new Request.Builder()
                .url(API_URL + path)
                .method(method, requestBody)
                .header("Authorization", token.startsWith("Bot ") ? token : "Bot " + token)
                .header("User-Agent", USER_AGENT)
                .build();

        try (Response response = jda.getHttpClient().newCall(request).execute()) {
            String responseBody = response.body() == null ? "" : response.body().string();

            if (response.isSuccessful())
                return responseBody.isEmpty() ? DataObject.empty() : DataObject.fromJson(responseBody);

            if (response.code() == 429)
                throw new RateLimitedException(response.header("Retry-After"));

            // Server errors are temporary, and should be tried again.
            if (response.code() >= 500)
                throw new IOException("Discord responded with " + response.code());

            int code = 0;
            try {
                code = DataObject.fromJson(responseBody).getInt("code", 0);
            } catch (RuntimeException ignored) {
                // Not a JSON response.
            }

            throw new ResponseException(method + " " + path + " - " + response.code() + " " + responseBody, response.code(), code);
        }
    }

    static class ResponseException extends IOException {

        private final int status;
        private final int code;

        ResponseException(String message, int status, int code) {
            super(message);
            this.status = status;
            this.code = code;
        }

        boolean isUnknownChannel() {
            return this.code == UNKNOWN_CHANNEL;
        }

    }

    static class RateLimitedException extends IOException {

        private final long retryAfterMillis;

        RateLimitedException(@Nullable String retryAfterSeconds) {
            super("Rate limited by Discord");
            long retryAfterMillis = 5000L;
            try {
                if (retryAfterSeconds != null)
                    retryAfterMillis = (long) (Double.parseDouble(retryAfterSeconds) * 1000) + 100L;
            } catch (NumberFormatException ignored) {
                // Using the default delay.
            }
            this.retryAfterMillis = retryAfterMillis;
        }

        long getRetryAfterMillis() {
            return this.retryAfterMillis;
        }

    }

}
