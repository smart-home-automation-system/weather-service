package cloud.cholewa.weather.opening;

import java.util.List;

/**
 * A room of {@code GET /home/heating/rooms} (heating-service >= 1.26.0, HAS-637), only what the openings need.<br>
 * {@code name} - the value of {@code RoomName}, read as text: a room this version of the SDK does not know would
 * otherwise fail the read of the whole house.<br>
 * {@code window.openings} - the switched-on opening sensors of the room; missing for a room without one.
 */
public record HeatingRoom(String name, Window window) {

    public record Window(List<Opening> openings) {
    }

    /**
     * {@code deviceId}, {@code name} - the registry id and name of the sensor.<br>
     * {@code state} - {@code open}, {@code closed} or {@code unknown}; whatever is not one of the first two says
     * nothing, never "closed".
     */
    public record Opening(Long deviceId, String name, String state) {

        private static final String OPEN = "open";
        private static final String CLOSED = "closed";

        public boolean isOpen() {
            return OPEN.equals(state);
        }

        public boolean isClosed() {
            return CLOSED.equals(state);
        }
    }

    //never null; one without an id is nobody's
    public List<Opening> openings() {
        return window == null || window.openings() == null
            ? List.of()
            : window.openings().stream().filter(opening -> opening.deviceId() != null).toList();
    }
}
