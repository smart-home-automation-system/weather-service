package cloud.cholewa.weather.config;

import io.netty.channel.ChannelOption;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;

//The WebClients of the services this one calls - the device registry, heating-service - each with its own timeouts and
//its own pool. Built from the injected builder - a prototype, so each gets a fresh
//one - or the calls would be untraced. Logbook logs every call from the reactive chain, with its traceId:
//cholewa-commons >= 1.10.0 puts its exchange filter on the injected builder, and the clients of shelly-client
//are built from it too - so no Logbook handler of our own here (HAS-304), or every call is logged twice
@Configuration
public class WebClientConfig {

    //Without a limit an idle connection stays in the pool for ever: after a restart of the target,
    //or once conntrack has forgotten it, the next call is written onto a dead socket - and a POST
    //is never repeated (the lesson of the gateway, HAS-212). The same limits as there
    static final Duration MAX_IDLE_TIME = Duration.ofMinutes(2);
    static final Duration MAX_LIFE_TIME = Duration.ofMinutes(30);

    //The air quality sensor on the home network (HAS-427): its address comes from the registry, so no base url
    static final Duration AIR_SENSOR_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration AIR_SENSOR_RESPONSE_TIMEOUT = Duration.ofSeconds(5);

    //Spring infers only close() and shutdown() as destroy methods, so the pools are named explicitly
    @Bean(destroyMethod = "dispose")
    ConnectionProvider databaseConnectionProvider() {
        return connectionProvider("database-service");
    }

    @Bean
    WebClient databaseWebClient(
        final WebClient.Builder webClientBuilder,
        final ConnectionProvider databaseConnectionProvider,
        final InternalServiceProperties properties
    ) {
        return webClient(webClientBuilder, databaseConnectionProvider, properties.database());
    }

    @Bean(destroyMethod = "dispose")
    ConnectionProvider heatingConnectionProvider() {
        return connectionProvider("heating-service");
    }

    @Bean
    WebClient heatingWebClient(
        final WebClient.Builder webClientBuilder,
        final ConnectionProvider heatingConnectionProvider,
        final InternalServiceProperties properties
    ) {
        return webClient(webClientBuilder, heatingConnectionProvider, properties.heating());
    }

    @Bean(destroyMethod = "dispose")
    ConnectionProvider airSensorConnectionProvider() {
        return connectionProvider("air-sensor");
    }

    @Bean
    WebClient airSensorWebClient(final WebClient.Builder webClientBuilder, final ConnectionProvider airSensorConnectionProvider) {
        final HttpClient httpClient = HttpClient.create(airSensorConnectionProvider)
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, Math.toIntExact(AIR_SENSOR_CONNECT_TIMEOUT.toMillis()))
            .responseTimeout(AIR_SENSOR_RESPONSE_TIMEOUT);
        return webClientBuilder.clientConnector(new ReactorClientHttpConnector(httpClient)).build();
    }

    static ConnectionProvider connectionProvider(final String name) {
        return ConnectionProvider.builder(name)
            .maxIdleTime(MAX_IDLE_TIME)
            .maxLifeTime(MAX_LIFE_TIME)
            .build();
    }

    static WebClient webClient(
        final WebClient.Builder webClientBuilder,
        final ConnectionProvider connectionProvider,
        final InternalServiceProperties.Endpoint endpoint
    ) {
        final HttpClient httpClient = HttpClient.create(connectionProvider)
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, Math.toIntExact(endpoint.connectTimeout().toMillis()))
            .responseTimeout(endpoint.responseTimeout());

        return webClientBuilder
            .baseUrl(endpoint.url())
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .build();
    }
}
