package com.chatsystem.desktop.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class ClientConfigTest {
    @Test
    void derivesDefaultSocketEndpointAndResolvesRestPaths() {
        ClientConfig httpConfig = ClientConfig.defaults();
        assertEquals("127.0.0.1", httpConfig.socketHost());
        assertEquals(9090, httpConfig.socketPort());
        assertEquals(URI.create("http://127.0.0.1:8080/api/v1/auth/me"), httpConfig.resolve("/api/v1/auth/me"));

        ClientConfig httpsConfig = new ClientConfig(
                URI.create("https://chat.example.test:8443/"),
                Duration.ofSeconds(3),
                Duration.ofSeconds(10),
                Path.of("client-truststore.p12"),
                "secret"
        );
        assertEquals("chat.example.test", httpsConfig.socketHost());
        assertEquals(9090, httpsConfig.socketPort());
        assertEquals(URI.create("https://chat.example.test:8443/api/v1/health"), httpsConfig.resolve("api/v1/health"));
    }

    @Test
    void loadsPropertiesWithSocketOverridesAndRejectsInvalidSchemesOrPorts() {
        Properties props = new Properties();
        props.setProperty(ClientConfig.BASE_URL_PROPERTY, "https://api.whatsup.test");
        props.setProperty(ClientConfig.SOCKET_HOST_PROPERTY, "socket.whatsup.test");
        props.setProperty(ClientConfig.SOCKET_PORT_PROPERTY, "9191");
        props.setProperty(ClientConfig.CONNECT_TIMEOUT_SEC_PROPERTY, "7");
        props.setProperty(ClientConfig.REQUEST_TIMEOUT_SEC_PROPERTY, "30");

        ClientConfig parsed = ClientConfig.fromProperties(props);
        assertEquals(URI.create("https://api.whatsup.test"), parsed.baseUri());
        assertEquals("socket.whatsup.test", parsed.socketHost());
        assertEquals(9191, parsed.socketPort());
        assertEquals(Duration.ofSeconds(7), parsed.connectTimeout());
        assertEquals(Duration.ofSeconds(30), parsed.requestTimeout());
        assertNull(parsed.tlsTrustStore());

        Properties fallbackHostProps = new Properties();
        fallbackHostProps.setProperty(ClientConfig.BASE_URL_PROPERTY, "http://10.0.0.5:8080");
        ClientConfig fallbackHostConfig = ClientConfig.fromProperties(fallbackHostProps);
        assertEquals("10.0.0.5", fallbackHostConfig.socketHost());
        assertEquals(9090, fallbackHostConfig.socketPort());

        Properties badScheme = new Properties();
        badScheme.setProperty(ClientConfig.BASE_URL_PROPERTY, "ftp://invalid.test");
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.fromProperties(badScheme));

        Properties badPort = new Properties();
        badPort.setProperty(ClientConfig.SOCKET_PORT_PROPERTY, "70000");
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.fromProperties(badPort));
    }
}
