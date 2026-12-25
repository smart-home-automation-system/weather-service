package cloud.cholewa.weather.rain;

import cloud.cholewa.weather.opening.HeatingRoom.Opening;

//A watched window or door as heating-service lists it: its sensor and its room, null when the answer names none
record WatchedOpening(Opening opening, String room) {

    long sensor() {
        return opening.deviceId();
    }

    //the registry name of the sensor, its id when the answer gives no name
    String name() {
        return opening.name() == null ? nameOf(sensor()) : opening.name();
    }

    boolean isOpen() {
        return opening.isOpen();
    }

    boolean isClosed() {
        return opening.isClosed();
    }

    static String nameOf(final long sensor) {
        return "Opening sensor " + sensor;
    }
}
