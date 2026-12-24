package cloud.cholewa.weather.rain;

import java.math.BigDecimal;
import java.time.Instant;

//The counter of the rain gauge went up: when, by how many mm and to what. afterGap - the gauge had not been read
//for so long before it that nobody knows when the rain fell: it is an amount, never a rate
record Rise(Instant at, BigDecimal amount, BigDecimal counter, boolean afterGap) {
}
