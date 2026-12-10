final class CostModel {
    static final double TRUCK_MILES_PER_GALLON = 8.0;
    static final double VEHICLE_COST_PER_MILE = 0.25;
    static final double DRIVER_COST_PER_HOUR = 25.0;

    /** Utility class; cost assumptions are accessed as immutable shared constants. */
    private CostModel() {
    }

    /**
     * Calculates fuel, vehicle operating cost, and labor for a distance/time snapshot.
     * Distances are supplied in meters and durations in seconds.
     */
    static double calculate(long distanceMeters, long totalSeconds, double dieselPricePerGallon) {
        double miles = distanceMeters / 1609.344;
        double hours = totalSeconds / 3600.0;
        return miles * (dieselPricePerGallon / TRUCK_MILES_PER_GALLON + VEHICLE_COST_PER_MILE)
                + hours * DRIVER_COST_PER_HOUR;
    }
}
