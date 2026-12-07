package com.chatsystem.server.config;

import com.chatsystem.common.api.ApiHeaders;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Externalized ChatSystem server configuration properties under {@code chatsystem.*}. */
@ConfigurationProperties(prefix = "chatsystem")
public record ChatServerProperties(SocketProperties socket, SmtpProperties smtp, LlmProperties llm) {
    public ChatServerProperties {
        socket = socket != null
                ? socket
                : new SocketProperties(
                        ApiHeaders.SOCKET_DEFAULT_HOST,
                        ApiHeaders.SOCKET_DEFAULT_PORT,
                        ApiHeaders.SOCKET_DEFAULT_AUTH_TIMEOUT_SEC,
                        ApiHeaders.SOCKET_DEFAULT_HEARTBEAT_INTERVAL_SEC,
                        60,
                        10,
                        500
                );
        smtp = smtp != null ? smtp : new SmtpProperties("smtp.gmail.com", 587, "", "");
        llm = llm != null ? llm : new LlmProperties("https://api.meta.ai/v1", "muse-spark-1.3-contributor", "", 15);
    }

    public record SocketProperties(
            String host,
            Integer port,
            int authTimeoutSec,
            int heartbeatIntervalSec,
            int heartbeatTimeoutSec,
            int presenceOfflineGraceSec,
            int syncBufferSizePerUser
    ) {
        public SocketProperties {
            host = (host == null || host.isBlank()) ? ApiHeaders.SOCKET_DEFAULT_HOST : host.trim();
            int resolvedPort = port != null ? port : ApiHeaders.SOCKET_DEFAULT_PORT;
            if (resolvedPort < 0 || resolvedPort > 65535) {
                throw new IllegalArgumentException("socket port must be between 0 and 65535, got: " + resolvedPort);
            }
            port = resolvedPort;
            authTimeoutSec = authTimeoutSec > 0 ? authTimeoutSec : ApiHeaders.SOCKET_DEFAULT_AUTH_TIMEOUT_SEC;
            heartbeatIntervalSec = heartbeatIntervalSec > 0
                    ? heartbeatIntervalSec
                    : ApiHeaders.SOCKET_DEFAULT_HEARTBEAT_INTERVAL_SEC;
            heartbeatTimeoutSec = heartbeatTimeoutSec > 0 ? heartbeatTimeoutSec : 60;
            presenceOfflineGraceSec = presenceOfflineGraceSec >= 0 ? presenceOfflineGraceSec : 10;
            syncBufferSizePerUser = syncBufferSizePerUser > 0 ? syncBufferSizePerUser : 500;
        }
    }

    public record SmtpProperties(String host, int port, String username, String password) {
        public SmtpProperties {
            host = (host == null || host.isBlank()) ? "smtp.gmail.com" : host;
            port = port > 0 ? port : 587;
            username = username == null ? "" : username;
            password = password == null ? "" : password;
        }
    }

    public record LlmProperties(String baseUrl, String model, String apiKey, int timeoutSec) {
        public LlmProperties {
            baseUrl = (baseUrl == null || baseUrl.isBlank()) ? "https://api.meta.ai/v1" : baseUrl;
            model = (model == null || model.isBlank()) ? "muse-spark-1.3-contributor" : model;
            apiKey = apiKey == null ? "" : apiKey;
            timeoutSec = timeoutSec > 0 ? timeoutSec : 15;
        }
    }
}
