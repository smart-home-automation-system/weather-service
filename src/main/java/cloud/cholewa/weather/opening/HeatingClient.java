package cloud.cholewa.weather.opening;

import cloud.cholewa.commons.error.DownstreamErrors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;

//The rooms of heating-service with their opening sensors (HAS-638) - it knows the state of a sensor from every gateway
//that hears it, one gateway alone may hold a stale "open". What a failing heating-service says goes to the log, never
//further; no body at all, or one that is not a list, is a failed call - never a house without windows
@Slf4j
@Component
public class HeatingClient {

    private static final ParameterizedTypeReference<List<HeatingRoom>> ROOMS = new ParameterizedTypeReference<>() {
    };

    private final WebClient heatingWebClient;

    public HeatingClient(@Qualifier("heatingWebClient") final WebClient heatingWebClient) {
        this.heatingWebClient = heatingWebClient;
    }

    public Mono<List<HeatingRoom>> getRooms() {
        return heatingWebClient
            .get()
            .uri("/home/heating/rooms")
            .retrieve()
            .onStatus(HttpStatusCode::isError, response -> DownstreamErrors.read(response)
                .map(error -> {
                    log.warn("heating-service answered {} to the read of the rooms: {}",
                        error.status().value(), error.errors());
                    return new HeatingCallException("heating-service answered " + error.status().value());
                }))
            .bodyToMono(ROOMS)
            .switchIfEmpty(Mono.error(() -> new HeatingCallException("heating-service answered without a list")));
    }
}
