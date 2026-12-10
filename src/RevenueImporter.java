import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

final class RevenueImporter {
    private static final Map<String, BigDecimal> SERVICE_MEDIAN_REVENUE = Map.ofEntries(
            Map.entry("2_man_delivery", new BigDecimal("134.62")),
            Map.entry("whiteglove_delivery", new BigDecimal("182.74")),
            Map.entry("white glove 2 man", new BigDecimal("88.17")),
            Map.entry("threshold_delivery", new BigDecimal("87.69")),
            Map.entry("b2b delivery", new BigDecimal("46.18")),
            Map.entry("delivery_only", new BigDecimal("109.80")),
            Map.entry("delivery_no_signature", new BigDecimal("78.10")),
            Map.entry("threshold 2 man", new BigDecimal("89.43")),
            Map.entry("b2c 2 man", new BigDecimal("103.96")),
            Map.entry("pickup_only", new BigDecimal("188.50")),
            Map.entry("basic 1 man", new BigDecimal("55.00")),
            Map.entry("2_man_white_glove_delivery", new BigDecimal("332.84")),
            Map.entry("threshold_pickup", new BigDecimal("91.05")),
            Map.entry("recovery only", new BigDecimal("0.00")),
            Map.entry("threshold 1 man", new BigDecimal("73.05")),
            Map.entry("pickup_delivery", new BigDecimal("200.84")),
            Map.entry("pickup_linehaul_del", new BigDecimal("210.30")));

    /** Utility class; revenue allocation is performed through static methods. */
    private RevenueImporter() {
    }

    /**
     * Hash-indexes the revenue report by HAWB/MAWB, matches each route/stop,
     * estimates missing charges with service medians, and records ambiguity warnings.
     */
    static List<RouteRevenue> allocate(Path reportPath, List<ManifestImporter.RouteSummary> routes)
            throws IOException {
        Map<RevenueKey, BigDecimal> exactAmounts = new LinkedHashMap<>();
        Map<String, List<Map.Entry<RevenueKey, BigDecimal>>> byHawb = new LinkedHashMap<>();
        try (Reader reader = Files.newBufferedReader(reportPath, StandardCharsets.UTF_8);
                CSVParser parser = CSVFormat.DEFAULT.builder()
                        .setHeader()
                        .setSkipHeaderRecord(true)
                        .setIgnoreSurroundingSpaces(true)
                        .get()
                        .parse(reader)) {
            if (!parser.getHeaderMap().containsKey("HAWB")
                    || !parser.getHeaderMap().containsKey("MAWB")
                    || parser.getHeaderMap().isEmpty()) {
                throw new IllegalArgumentException("Revenue report must contain HAWB and MAWB columns.");
            }
            String chargeHeader = parser.getHeaderNames().get(parser.getHeaderNames().size() - 1);
            for (CSVRecord record : parser) {
                RevenueKey key = RevenueKey.of(record.get("HAWB"), record.get("MAWB"));
                BigDecimal amount = parseMoney(record.get(chargeHeader));
                exactAmounts.merge(key, amount, BigDecimal::max);
            }
        }
        exactAmounts.forEach((key, amount) -> byHawb
                .computeIfAbsent(key.hawb(), ignored -> new ArrayList<>())
                .add(Map.entry(key, amount)));

        List<RouteRevenue> results = new ArrayList<>();
        Map<RevenueKey, List<Integer>> matchedRoutes = new LinkedHashMap<>();
        for (int routeIndex = 0; routeIndex < routes.size(); routeIndex++) {
            ManifestImporter.RouteSummary route = routes.get(routeIndex);
            BigDecimal routeRevenue = BigDecimal.ZERO;
            int matched = 0;
            int unmatched = 0;
            List<String> warnings = new ArrayList<>();
            Map<RevenueKey, RevenueKey> allocatedAtStops = new LinkedHashMap<>();
            Map<RevenueKey, Integer> occurrenceCounts = new LinkedHashMap<>();
            List<StopRevenue> stopRevenues = new ArrayList<>();

            for (ManifestImporter.StopSummary stop : route.stops()) {
                BigDecimal stopRevenue = BigDecimal.ZERO;
                int stopMatched = 0;
                int stopUnmatched = 0;
                int stopEstimated = 0;
                for (ManifestImporter.ShipmentReference shipment : stop.shipments()) {
                    RevenueKey requestedKey = RevenueKey.of(shipment.hawb(), shipment.mawb());
                    occurrenceCounts.merge(requestedKey, 1, Integer::sum);
                    if (allocatedAtStops.containsKey(requestedKey)) {
                        continue;
                    }
                    if (requestedKey.hawb().isEmpty()) {
                        unmatched++;
                        stopUnmatched++;
                        stopEstimated++;
                        stopRevenue = stopRevenue.add(medianRevenue(shipment.serviceType()));
                        continue;
                    }

                    Match match = findAmount(requestedKey, exactAmounts, byHawb);
                    if (match == null) {
                        unmatched++;
                        stopUnmatched++;
                        stopRevenue = stopRevenue.add(medianRevenue(shipment.serviceType()));
                        stopEstimated++;
                        continue;
                    }
                    if (match.ambiguous()) {
                        warnings.add("HAWB " + requestedKey.hawb()
                                + " matches multiple MAWBs; revenue was not allocated.");
                        unmatched++;
                        stopUnmatched++;
                        stopRevenue = stopRevenue.add(medianRevenue(shipment.serviceType()));
                        stopEstimated++;
                        continue;
                    }
                    routeRevenue = routeRevenue.add(match.amount());
                    stopRevenue = stopRevenue.add(match.amount());
                    matched++;
                    stopMatched++;
                    allocatedAtStops.put(requestedKey, match.key());
                    matchedRoutes.computeIfAbsent(match.key(), ignored -> new ArrayList<>()).add(routeIndex);
                }
                stopRevenues.add(new StopRevenue(stop.address(), stop.shipments(), stopRevenue,
                        stopMatched, stopUnmatched, stopEstimated));
            }
            occurrenceCounts.forEach((key, count) -> {
                if (count > 2) {
                    warnings.add("HAWB/MAWB " + key.display() + " appears " + count
                            + " times in this route; revenue was counted once.");
                }
            });
            results.add(new RouteRevenue(stopRevenues.stream()
                    .map(StopRevenue::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add), matched, unmatched, List.copyOf(stopRevenues),
                    new ArrayList<>(warnings)));
        }

        matchedRoutes.forEach((key, routeIndexes) -> {
            List<Integer> distinctRouteIndexes = routeIndexes.stream().distinct().toList();
            if (distinctRouteIndexes.size() > 1) {
                String routeNames = distinctRouteIndexes.stream()
                        .map(routes::get)
                        .map(ManifestImporter.RouteSummary::name)
                        .distinct()
                        .reduce((first, next) -> first + ", " + next)
                        .orElse("");
                String warning = "Revenue key " + key.display()
                        + " matched more than one route: " + routeNames + ".";
                distinctRouteIndexes.forEach(routeIndex -> results.get(routeIndex).warnings().add(warning));
            }
        });
        return results;
    }

    /** Returns a normalized service median, defaulting to delivery_only for unknown services. */
    private static BigDecimal medianRevenue(String serviceType) {
        return SERVICE_MEDIAN_REVENUE.getOrDefault(
                serviceType.trim().toLowerCase(Locale.ROOT),
                SERVICE_MEDIAN_REVENUE.get("delivery_only"));
    }

    /**
     * Performs exact pair lookup first, then a HAWB-only fallback only for a unique MAWB.
     */
    private static Match findAmount(RevenueKey requested, Map<RevenueKey, BigDecimal> exactAmounts,
            Map<String, List<Map.Entry<RevenueKey, BigDecimal>>> byHawb) {
        BigDecimal exact = exactAmounts.get(requested);
        if (exact != null) {
            return new Match(requested, exact, false);
        }
        if (!requested.mawb().isEmpty()) {
            return null;
        }
        List<Map.Entry<RevenueKey, BigDecimal>> candidates = byHawb.getOrDefault(requested.hawb(), List.of());
        if (candidates.isEmpty()) {
            return null;
        }
        List<RevenueKey> distinctKeys = candidates.stream().map(Map.Entry::getKey).distinct().toList();
        if (distinctKeys.size() != 1) {
            return new Match(requested, BigDecimal.ZERO, true);
        }
        RevenueKey matchedKey = distinctKeys.get(0);
        return new Match(matchedKey, candidates.get(0).getValue(), false);
    }

    /** Parses currency text by removing dollar signs, commas, and surrounding whitespace. */
    private static BigDecimal parseMoney(String value) {
        if (value == null || value.isBlank() || "-".equals(value.trim())) {
            return BigDecimal.ZERO;
        }
        String normalized = value.replace("$", "").replace(",", "").trim();
        return new BigDecimal(normalized);
    }

    /** Normalizes HAWB/MAWB values and treats a dash as a missing identifier. */
    static String normalizeIdentifier(String value) {
        return value == null ? "" : value.trim()
                .replace("\u00a0", " ")
                .toUpperCase(Locale.ROOT)
                .replaceAll("^-$", "")
                .trim();
    }

    record RouteRevenue(BigDecimal amount, int matchedShipments, int unmatchedShipments,
            List<StopRevenue> stops, List<String> warnings) {
        /** Finds this route's revenue allocation for a stop by address or shipment identity. */
        StopRevenue findStop(ManifestImporter.StopSummary stop) {
            for (StopRevenue stopRevenue : stops) {
                if (stopRevenue.address().equals(stop.address())
                        || stop.shipments().stream().anyMatch(stopRevenue.shipments()::contains)) {
                    return stopRevenue;
                }
            }
            return new StopRevenue(stop.address(), stop.shipments(), BigDecimal.ZERO, 0,
                    stop.shipments().size(), stop.shipments().size());
        }

        /** Counts shipments in the route whose revenue came from a service median. */
        int estimatedShipments() {
            return stops.stream().mapToInt(StopRevenue::estimatedShipments).sum();
        }
    }

    record StopRevenue(String address, List<ManifestImporter.ShipmentReference> shipments,
            BigDecimal amount, int matchedShipments, int unmatchedShipments, int estimatedShipments) {
    }

    record RevenueKey(String hawb, String mawb) {
        /** Creates a normalized hash key for exact revenue matching. */
        static RevenueKey of(String hawb, String mawb) {
            return new RevenueKey(normalizeIdentifier(hawb), normalizeIdentifier(mawb));
        }

        /** Formats the key for user-visible discrepancy warnings. */
        String display() {
            return hawb + (mawb.isEmpty() ? "" : "/" + mawb);
        }
    }

    private record Match(RevenueKey key, BigDecimal amount, boolean ambiguous) {
    }
}
