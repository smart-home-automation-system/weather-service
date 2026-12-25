package cloud.cholewa.weather.opening;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.test.StepVerifier;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class HeatingClientTest {

    private final ListAppender<ILoggingEvent> clientLog = new ListAppender<>();
    private MockWebServer server;
    private HeatingClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        client = new HeatingClient(WebClient.builder().baseUrl("http://localhost:" + server.getPort()).build());
        clientLog.start();
        ((Logger) LoggerFactory.getLogger(HeatingClient.class)).addAppender(clientLog);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(HeatingClient.class)).detachAppender(clientLog);
        server.close();
    }

    //an answer of heating-service 1.26.0 (2026-12-25), cut to three rooms: with a sensor, without one, and one of a name
    //no version of the SDK knows
    @Test
    void should_read_the_openings_of_the_rooms() throws InterruptedException {
        server.enqueue(json("""
            [{"name":"bedroom","mode":"HEATING","heatingEnabled":false,
              "temperature":{"value":22.2,"updatedAt":"2026-12-25T10:26:33.45920222"},
              "window":{"state":"open","openSince":"2026-12-25T09:12:01","hold":true,"openings":[
                {"deviceId":56,"name":"Bedroom door","state":"open","since":"2026-12-25T09:12:01"},
                {"deviceId":57,"name":"Bedroom window main","state":"closed","since":"2026-11-10T14:44:19"},
                {"deviceId":58,"name":"Bedroom window second","state":"unknown"}]},
              "heaters":[{"type":"radiator","working":false}]},
             {"name":"loft","window":{"state":"no sensor","hold":false}},
             {"name":"winter garden"}]
            """));

        client.getRooms().as(StepVerifier::create)
            .assertNext(rooms -> {
                assertThat(rooms).extracting(HeatingRoom::name).containsExactly("bedroom", "loft", "winter garden");
                assertThat(rooms.getFirst().openings()).extracting(HeatingRoom.Opening::deviceId).containsExactly(56L, 57L, 58L);
                assertThat(rooms.getFirst().openings()).extracting(HeatingRoom.Opening::isOpen).containsExactly(true, false, false);
                assertThat(rooms.getFirst().openings()).extracting(HeatingRoom.Opening::isClosed).containsExactly(false, true, false);
                assertThat(rooms.get(1).openings()).isEmpty();
                assertThat(rooms.get(2).openings()).isEmpty();
            })
            .verifyComplete();

        final RecordedRequest request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("GET");
        assertThat(request.getUrl().encodedPath()).isEqualTo("/home/heating/rooms");
    }

    @Test
    void should_fail_when_heating_service_fails() {
        server.enqueue(new MockResponse.Builder().code(503)
            .addHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .body("{\"errors\":[{\"message\":\"Internal error\"}]}").build());

        client.getRooms().as(StepVerifier::create)
            .expectErrorSatisfies(e -> assertThat(e)
                .isInstanceOf(HeatingCallException.class)
                .hasMessage("heating-service answered 503"))
            .verify();

        assertThat(clientLog.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("503");
        });
    }

    @Test
    void should_fail_on_an_answer_without_a_body() {
        server.enqueue(new MockResponse.Builder().code(200).build());

        client.getRooms().as(StepVerifier::create)
            .expectErrorSatisfies(e -> assertThat(e)
                .isInstanceOf(HeatingCallException.class)
                .hasMessage("heating-service answered without a list"))
            .verify();
    }

    @Test
    void should_fail_on_an_answer_that_is_not_a_list() {
        server.enqueue(json("{}"));

        client.getRooms().as(StepVerifier::create)
            .expectError()
            .verify();
    }

    private static MockResponse json(final String body) {
        return new MockResponse.Builder()
            .addHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .body(body)
            .build();
    }
}
