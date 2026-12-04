package org.eclipse.slm.common.parent.client;

import feign.Request;
import feign.RetryableException;
import feign.Retryer;
import org.eclipse.slm.common.restclient.feign.auth.BearerTokenAuthRequestInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.support.FeignHttpMessageConverters;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.mockito.Mockito;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AbstractApiClientTest {

    interface ThingsApi {
        @RequestMapping(value = "/things", method = RequestMethod.POST)
        Map<String, Object> create(@RequestBody Map<String, Object> thing);
    }

    private static class Client extends AbstractApiClient {
        Client(String baseUrl) {
            super(baseUrl, messageConverters(),
                    new BearerTokenAuthRequestInterceptor("tok"));
        }

        private static ObjectProvider<FeignHttpMessageConverters> messageConverters() {
            var converters = Mockito.mock(FeignHttpMessageConverters.class);
            List<HttpMessageConverter<?>> converterList = List.of(new JacksonJsonHttpMessageConverter());
            Mockito.when(converters.getConverters()).thenReturn(converterList);
            var beanFactory = new DefaultListableBeanFactory();
            beanFactory.registerSingleton("feignHttpMessageConverters", converters);
            return beanFactory.getBeanProvider(FeignHttpMessageConverters.class);
        }

        ThingsApi api(Request.Options options, Retryer retryer) {
            return buildFeignClient(ThingsApi.class, this.baseUrl, options, retryer);
        }

        ThingsApi defaultApi() {
            return buildFeignClient(ThingsApi.class, this.baseUrl);
        }
    }

    /** Accepts connections, reads nothing and never answers (or closes them right away). */
    private ServerSocket server;
    private final AtomicInteger connections = new AtomicInteger();
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private volatile boolean closeImmediately;

    @BeforeEach
    void startServer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        var acceptor = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    var socket = server.accept();
                    connections.incrementAndGet();
                    if (closeImmediately) {
                        socket.getInputStream().read(new byte[8192]);
                        socket.close();
                    } else {
                        sockets.add(socket);
                    }
                } catch (IOException e) {
                    return;
                }
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
    }

    @AfterEach
    void stopServer() throws IOException {
        server.close();
        for (var socket : sockets) {
            socket.close();
        }
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getLocalPort();
    }

    private static Request.Options oneSecond() {
        return new Request.Options(1, TimeUnit.SECONDS, 1, TimeUnit.SECONDS, true);
    }

    @Test
    void readTimeoutOfTheOptionsIsAppliedAndNeverRetryDoesNotResend() {
        var api = new Client(baseUrl()).api(oneSecond(), Retryer.NEVER_RETRY);

        var start = System.nanoTime();
        assertThatThrownBy(() -> api.create(Map.of("a", 1))).isInstanceOf(RetryableException.class);
        var elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(elapsedMillis).isBetween(900L, 5000L);
        assertThat(connections).hasValue(1);
    }

    @Test
    void closedConnectionIsNotResent() {
        closeImmediately = true;
        var api = new Client(baseUrl()).api(oneSecond(), Retryer.NEVER_RETRY);

        assertThatThrownBy(() -> api.create(Map.of("a", 1))).isInstanceOf(RetryableException.class);

        assertThat(connections).hasValue(1);
    }

    @Test
    void givenRetryerIsUsed() {
        closeImmediately = true;
        var api = new Client(baseUrl()).api(oneSecond(), new Retryer.Default(1, 1, 3));

        assertThatThrownBy(() -> api.create(Map.of("a", 1))).isInstanceOf(RetryableException.class);

        assertThat(connections).hasValue(3);
    }

    @Test
    void existingMethodKeepsFeignDefaults() {
        closeImmediately = true;
        var api = new Client(baseUrl()).defaultApi();

        assertThatThrownBy(() -> api.create(Map.of("a", 1))).isInstanceOf(RetryableException.class);

        // Feign's default retryer: 5 attempts
        assertThat(connections).hasValue(5);
    }
}
