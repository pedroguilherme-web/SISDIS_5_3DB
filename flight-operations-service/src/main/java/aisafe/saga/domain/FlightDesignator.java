package aisafe.saga.domain;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;

/** Variant A1: a flight operation is identified by flight number + UTC departure date, e.g. TP1234-20261229. */
public final class FlightDesignator {

    private static final Pattern FLIGHT_NUMBER = Pattern.compile("^[A-Z0-9]{2}[0-9]{1,4}$");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private FlightDesignator() {
    }

    public static String of(String flightNumber, OffsetDateTime departure) {
        if (flightNumber == null || !FLIGHT_NUMBER.matcher(flightNumber).matches()) {
            throw new IllegalArgumentException("flightNumber must be an airline code and a number, e.g. TP1234");
        }
        return flightNumber + "-" + departure.withOffsetSameInstant(ZoneOffset.UTC).format(DAY);
    }
}
