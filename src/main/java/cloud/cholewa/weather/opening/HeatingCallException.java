package cloud.cholewa.weather.opening;

//a read of the rooms of heating-service that did not end with their openings; never answered - the rain is told
//without the state of the windows then
public class HeatingCallException extends RuntimeException {

    public HeatingCallException(final String message) {
        super(message);
    }
}
