package cloud.cholewa.weather.rain;

import java.util.List;

//The watched openings as the start of the rain tells them: known - their state could be read; devices - the ones that
//are not closed, each "<registry name>: <room>", " (?)" after it when its state is unknown. Known without devices is
//"all closed"
record OpenOpenings(boolean known, List<String> devices) {

    static final OpenOpenings UNREADABLE = new OpenOpenings(false, List.of());
}
