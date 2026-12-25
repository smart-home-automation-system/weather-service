package cloud.cholewa.weather.opening;

//a read of the rooms of heating-service that did not end with their openings; never answered - the start of the
//rain is told without the state of the windows then, and while it goes on nothing is told until the next read
public class HeatingCallException extends RuntimeException {

    public HeatingCallException(final String message) {
        super(message);
    }
}
