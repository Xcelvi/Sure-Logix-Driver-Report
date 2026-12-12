import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class GoogleMapsRouter {
    private static final URI ROUTES_ENDPOINT = URI.create("https://routes.googleapis.com/directions/v2:computeRoutes");
    private static final String FIELD_MASK = "routes.legs.distanceMeters,routes.legs.duration,geocodingResults";
    private static final int MAX_INTERMEDIATE_WAYPOINTS = 25;
    private static final Gson GSON = new Gson();

    private final String apiKey;
    private final HttpClient httpClient;
    private final String originAddress;

    /** Creates a router with a standard HTTP client and connection timeout. */
    GoogleMapsRouter(String apiKey, String originAddress) {
        this(apiKey, originAddress, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build());
    }

    /** Validates the API key and accepts an injectable HTTP client for testing. */
    GoogleMapsRouter(String apiKey, String originAddress, HttpClient httpClient) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("GOOGLE_MAPS_API_KEY is not set.");
        }
        if (originAddress == null || originAddress.isBlank()) {
            throw new IllegalArgumentException("Enter a starting address before importing the manifest.");
        }
        this.apiKey = apiKey;
        this.originAddress = originAddress.trim();
        this.httpClient = httpClient;
    }

    /** Creates a router from the API-key environment variable and the supplied starting address. */
    static GoogleMapsRouter fromEnvironment(String originAddress) {
        return new GoogleMapsRouter(System.getenv("GOOGLE_MAPS_API_KEY"), originAddress);
    }

    /** Validates the starting address by requiring a Google place ID for it. */
    String validateOrigin() throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.add("origin", waypoint(originAddress));
        body.add("destination", waypoint(originAddress));
        body.addProperty("travelMode", "DRIVE");
        HttpRequest request = HttpRequest.newBuilder(ROUTES_ENDPOINT)
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("X-Goog-Api-Key", apiKey)
                .header("X-Goog-FieldMask", "geocodingResults.origin")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        JsonObject payload = JsonParser.parseString(response.body()).getAsJsonObject();
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException(routeError(payload, response.statusCode()));
        }
        List<String> placeIds = parsePlaceIds(payload, 2);
        if (placeIds.get(0) == null || placeIds.get(0).isBlank()) {
            throw new IllegalArgumentException("Google Maps could not validate the starting address: "
                    + originAddress);
        }
        return originAddress;
    }

    /**
     * Routes depot → stops → depot, deduplicates Google-resolved places, and merges
     * duplicate stop metadata before recalculating the final path.
     */
    RouteEstimate calculate(ManifestImporter.RouteSummary route) throws IOException, InterruptedException {
        List<String> stopAddresses = route.stops().stream()
                .map(ManifestImporter.StopSummary::address)
                .toList();
        RouteRun initialRun = calculateAddresses(stopAddresses);
        List<Integer> uniqueIndexes = uniqueStopIndexes(stopAddresses, initialRun.placeIds());
        List<String> uniqueAddresses = uniqueIndexes.stream()
                .map(stopAddresses::get)
                .toList();

        RouteRun finalRun = uniqueAddresses.equals(stopAddresses)
                ? initialRun
                : calculateAddresses(uniqueAddresses);
        return new RouteEstimate(route, originAddress,
                mergeStops(route.stops(), uniqueIndexes, initialRun.placeIds()),
                finalRun.legs());
    }

    /** Routes all addresses while splitting requests at Google's intermediate-waypoint limit. */
    private RouteRun calculateAddresses(List<String> stopAddresses) throws IOException, InterruptedException {
        List<String> nodes = new ArrayList<>();
        nodes.add(originAddress);
        nodes.addAll(stopAddresses);
        nodes.add(originAddress);

        List<LegEstimate> legs = new ArrayList<>();
        List<String> placeIds = new ArrayList<>(nodes.size());
        for (int index = 0; index < nodes.size(); index++) {
            placeIds.add(null);
        }

        int segmentStart = 0;
        while (segmentStart < nodes.size() - 1) {
            int segmentEnd = Math.min(segmentStart + MAX_INTERMEDIATE_WAYPOINTS + 1, nodes.size() - 1);
            SegmentResult result = requestSegment(nodes.subList(segmentStart, segmentEnd + 1));
            legs.addAll(result.legs());
            copyPlaceIds(placeIds, segmentStart, result.placeIds());
            segmentStart = segmentEnd;
        }
        return new RouteRun(legs, placeIds);
    }

    /**
     * Sends one traffic-aware driving request and converts its legs/place IDs into internal values.
     * Missing metrics are accepted only for proven same-place zero-distance legs.
     */
    private SegmentResult requestSegment(List<String> addresses) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.add("origin", waypoint(addresses.get(0)));
        body.add("destination", waypoint(addresses.get(addresses.size() - 1)));
        JsonArray intermediates = new JsonArray();
        for (int index = 1; index < addresses.size() - 1; index++) {
            intermediates.add(waypoint(addresses.get(index)));
        }
        body.add("intermediates", intermediates);
        body.addProperty("travelMode", "DRIVE");
        body.addProperty("routingPreference", "TRAFFIC_AWARE");
        body.addProperty("computeAlternativeRoutes", false);
        body.addProperty("languageCode", "en-US");
        body.addProperty("regionCode", "US");
        body.addProperty("units", "IMPERIAL");

        HttpRequest request = HttpRequest.newBuilder(ROUTES_ENDPOINT)
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("X-Goog-Api-Key", apiKey)
                .header("X-Goog-FieldMask", FIELD_MASK)
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        JsonObject payload = JsonParser.parseString(response.body()).getAsJsonObject();
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException(routeError(payload, response.statusCode()));
        }

        JsonArray routes = payload.getAsJsonArray("routes");
        if (routes == null || routes.isEmpty()) {
            throw new IOException("Google Maps returned no drivable route for these stops.");
        }
        JsonArray routeLegs = routes.get(0).getAsJsonObject().getAsJsonArray("legs");
        if (routeLegs == null || routeLegs.size() != addresses.size() - 1) {
            throw new IOException("Google Maps returned an incomplete route.");
        }

        List<String> placeIds = parsePlaceIds(payload, addresses.size());
        List<LegEstimate> legs = new ArrayList<>(routeLegs.size());
        for (int index = 0; index < routeLegs.size(); index++) {
            JsonObject leg = routeLegs.get(index).getAsJsonObject();
            boolean samePlace = samePlace(addresses.get(index), addresses.get(index + 1),
                    placeIds.get(index), placeIds.get(index + 1));
            legs.add(new LegEstimate(
                    addresses.get(index + 1),
                    legLong(leg, "distanceMeters", "distance", samePlace),
                    legDuration(leg, samePlace)));
        }

        return new SegmentResult(legs, placeIds);
    }

    /** Detects duplicate physical locations by Google place ID or normalized address. */
    private static boolean samePlace(String firstAddress, String secondAddress,
            String firstPlaceId, String secondPlaceId) {
        return firstPlaceId != null && firstPlaceId.equals(secondPlaceId)
                || normalize(firstAddress).equals(normalize(secondAddress));
    }

    /** Builds one address-based Google Routes waypoint. */
    private static JsonObject waypoint(String address) {
        JsonObject waypoint = new JsonObject();
        waypoint.addProperty("address", address);
        return waypoint;
    }

    /** Extracts a readable Google API failure message. */
    private static String routeError(JsonObject payload, int statusCode) {
        JsonObject error = payload.getAsJsonObject("error");
        if (error != null && error.has("message")) {
            return "Google Maps request failed (" + statusCode + "): " + error.get("message").getAsString();
        }
        return "Google Maps request failed with HTTP " + statusCode + ".";
    }

    /** Maps Google geocoding results back to origin/intermediate/destination positions. */
    private static List<String> parsePlaceIds(JsonObject payload, int nodeCount) {
        List<String> placeIds = new ArrayList<>(nodeCount);
        for (int index = 0; index < nodeCount; index++) {
            placeIds.add(null);
        }
        JsonObject geocodingResults = payload.getAsJsonObject("geocodingResults");
        if (geocodingResults == null) {
            return placeIds;
        }
        placeIds.set(0, placeId(geocodingResults.getAsJsonObject("origin")));
        placeIds.set(nodeCount - 1, placeId(geocodingResults.getAsJsonObject("destination")));
        JsonArray intermediates = geocodingResults.getAsJsonArray("intermediates");
        if (intermediates != null) {
            for (JsonElement element : intermediates) {
                JsonObject intermediate = element.getAsJsonObject();
                int index = intermediate.get("intermediateWaypointRequestIndex").getAsInt() + 1;
                placeIds.set(index, placeId(intermediate));
            }
        }
        return placeIds;
    }

    /** Safely reads a place ID from one geocoding result. */
    private static String placeId(JsonObject result) {
        return result != null && result.has("placeId") ? result.get("placeId").getAsString() : null;
    }

    /** Copies segment place IDs into the corresponding positions of the full route. */
    private static void copyPlaceIds(List<String> destination, int segmentStart, List<String> source) {
        for (int index = 0; index < source.size(); index++) {
            String placeId = source.get(index);
            if (placeId != null && destination.get(segmentStart + index) == null) {
                destination.set(segmentStart + index, placeId);
            }
        }
    }

    /** Returns the first index for each unique address/place, excluding depot duplicates. */
    private static List<Integer> uniqueStopIndexes(List<String> addresses, List<String> nodePlaceIds) {
        if (nodePlaceIds.size() != addresses.size() + 2) {
            List<Integer> all = new ArrayList<>();
            for (int index = 0; index < addresses.size(); index++) {
                all.add(index);
            }
            return all;
        }
        String originPlaceId = nodePlaceIds.get(0);
        Set<String> visitedPlaces = new HashSet<>();
        if (originPlaceId != null) {
            visitedPlaces.add(originPlaceId);
        }
        Set<String> visitedAddresses = new LinkedHashSet<>();
        List<Integer> unique = new ArrayList<>();
        for (int index = 0; index < addresses.size(); index++) {
            String address = addresses.get(index);
            String placeId = nodePlaceIds.get(index + 1);
            String normalizedAddress = normalize(address);
            boolean duplicate = placeId != null ? !visitedPlaces.add(placeId)
                    : !visitedAddresses.add(normalizedAddress);
            if (!duplicate) {
                unique.add(index);
            }
        }
        return unique;
    }

    /** Combines duplicate stop records after Google identifies them as the same place. */
    private static List<ManifestImporter.StopSummary> mergeStops(List<ManifestImporter.StopSummary> originalStops,
            List<Integer> uniqueIndexes, List<String> nodePlaceIds) {
        List<ManifestImporter.StopSummary> merged = uniqueIndexes.stream()
                .map(originalStops::get)
                .map(stop -> new ManifestImporter.StopSummary(
                        stop.customer(), stop.address(), stop.serviceTypes(), stop.shipmentCount(),
                        stop.estimatedMinutes(),
                        stop.shipments()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        if (merged.size() == originalStops.size()) {
            return List.copyOf(merged);
        }

        java.util.Map<String, Integer> mergedIndexByPlace = new java.util.HashMap<>();
        for (int index = 0; index < uniqueIndexes.size(); index++) {
            String placeId = nodePlaceIds.get(uniqueIndexes.get(index) + 1);
            mergedIndexByPlace.put(placeId == null ? normalize(originalStops.get(uniqueIndexes.get(index)).address())
                    : placeId, index);
        }
        for (int originalIndex = 0; originalIndex < originalStops.size(); originalIndex++) {
            String placeId = nodePlaceIds.get(originalIndex + 1);
            String key = placeId == null ? normalize(originalStops.get(originalIndex).address()) : placeId;
            Integer mergedIndexValue = mergedIndexByPlace.get(key);
            if (mergedIndexValue == null) {
                continue;
            }
            int mergedIndex = mergedIndexValue;
            int uniqueOriginalIndex = uniqueIndexes.get(mergedIndex);
            if (originalIndex == uniqueOriginalIndex) {
                continue;
            }
            ManifestImporter.StopSummary first = merged.get(mergedIndex);
            ManifestImporter.StopSummary duplicate = originalStops.get(originalIndex);
            String services = String.join(", ", new LinkedHashSet<>(List.of(first.serviceTypes(), duplicate.serviceTypes())));
            merged.set(mergedIndex, new ManifestImporter.StopSummary(
                    mergeText(first.customer(), duplicate.customer()), first.address(), services,
                    first.shipmentCount() + duplicate.shipmentCount(),
                    first.estimatedMinutes() + duplicate.estimatedMinutes(),
                    mergeShipments(first.shipments(), duplicate.shipments())));
        }
        return List.copyOf(merged);
    }

    /** Merges comma-separated labels while removing duplicates. */
    private static String mergeText(String first, String second) {
        return String.join(", ", new LinkedHashSet<>(List.of(first, second)));
    }

    /** Concatenates shipment references from merged physical stops. */
    private static List<ManifestImporter.ShipmentReference> mergeShipments(
            List<ManifestImporter.ShipmentReference> first,
            List<ManifestImporter.ShipmentReference> second) {
        List<ManifestImporter.ShipmentReference> merged = new ArrayList<>(first);
        merged.addAll(second);
        return List.copyOf(merged);
    }

    /** Creates a punctuation/spacing-independent address comparison key. */
    private static String normalize(String address) {
        return address.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Converts Google's seconds string, such as 185s, to a long value. */
    private static long parseDuration(String duration) {
        if (!duration.endsWith("s")) {
            throw new IllegalArgumentException("Google Maps returned an unsupported duration: " + duration);
        }
        return Math.round(Double.parseDouble(duration.substring(0, duration.length() - 1)));
    }

    /** Reads a required numeric response field or raises a descriptive metric error. */
    private static long requiredLong(JsonObject object, String property, String label) {
        if (!object.has(property)) {
            throw new IllegalArgumentException("Google Maps response is missing leg " + label + ".");
        }
        return object.get(property).getAsLong();
    }

    /** Reads a leg number, allowing an omitted zero only for same-place legs. */
    private static long legLong(JsonObject object, String property, String label, boolean allowZero) {
        if (allowZero && !object.has(property)) {
            return 0;
        }
        return requiredLong(object, property, label);
    }

    /** Reads leg duration, allowing omitted zero only for same-place legs. */
    private static long legDuration(JsonObject object, boolean allowZero) {
        if (allowZero && !object.has("duration")) {
            return 0;
        }
        return parseDuration(requiredString(object, "duration", "duration"));
    }

    /** Reads a required string response field or raises a descriptive metric error. */
    private static String requiredString(JsonObject object, String property, String label) {
        if (!object.has(property)) {
            throw new IllegalArgumentException("Google Maps response is missing leg " + label + ".");
        }
        return object.get(property).getAsString();
    }

    record LegEstimate(String destinationAddress, long distanceMeters, long durationSeconds) {
    }

    record RouteEstimate(ManifestImporter.RouteSummary route, String originAddress,
            List<ManifestImporter.StopSummary> stops,
            List<LegEstimate> legs) {
        /** Sums driving distance across all route legs. */
        long totalDistanceMeters() {
            return legs.stream().mapToLong(LegEstimate::distanceMeters).sum();
        }

        /** Sums driving duration across all route legs, including the depot return. */
        long totalDurationSeconds() {
            return legs.stream().mapToLong(LegEstimate::durationSeconds).sum();
        }
    }

    private record RouteRun(List<LegEstimate> legs, List<String> placeIds) {
    }

    private record SegmentResult(List<LegEstimate> legs, List<String> placeIds) {
    }
}
