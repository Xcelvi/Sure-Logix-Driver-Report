import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

final class ManifestImporter {
    private static final int DEFAULT_STOP_MINUTES = 15;
    private static final Map<String, Integer> SERVICE_STOP_MINUTES = Map.ofEntries(
            Map.entry("white glove 2 man", 35),
            Map.entry("pickup_only", 30),
            Map.entry("2_man_delivery", 30),
            Map.entry("whiteglove_delivery", 45),
            Map.entry("threshold_delivery", 20),
            Map.entry("b2b delivery", 20),
            Map.entry("delivery_only", 20),
            Map.entry("delivery_no_signature", 15),
            Map.entry("threshold 2 man", 30),
            Map.entry("b2c 2 man", 20),
            Map.entry("basic 1 man", 25),
            Map.entry("2_man_white_glove_delivery", 35),
            Map.entry("threshold_pickup", 25),
            Map.entry("recovery only", 10),
            Map.entry("threshold 1 man", 25),
            Map.entry("pickup_delivery", 25),
            Map.entry("pickup_linehaul_del", 25));
    private static final Set<String> EXCLUDED_DRIVERS = Set.of(
            "customer pickup",
            "rocky m",
            "leanne",
            "stacey v",
            "leanne k",
            "aimee");
    private static final List<String> EXCLUDED_STOP_KEYWORDS = List.of(
            "convention center",
            "900 convention center blvd");
    private static final List<String> EXCLUDED_ROUTE_KEYWORDS = List.of(
            "airport");
    private static final int NIKE_STOP_MINUTES = 70;

    /** Utility class; instances are not needed. */
    private ManifestImporter() {
    }

    /**
     * Reads CSV or the first XLSX sheet, filters excluded routes, groups duplicate stops,
     * and calculates stop minutes while retaining shipment and customer metadata.
     */
    static List<RouteSummary> read(Path path) throws IOException {
        List<List<String>> rows = path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".xlsx")
                ? readWorkbook(path)
                : readCsv(path);
        if (rows.size() < 2) {
            throw new IllegalArgumentException("The selected file has a header row but no manifest records.");
        }

        Map<String, Integer> columns = indexHeaders(rows.get(0));
        int routeColumn = requireColumn(columns, "Route Name");
        int addressColumn = columns.getOrDefault("address", -1);
        int lineColumn = columns.getOrDefault("line1", -1);
        if (addressColumn < 0 && lineColumn < 0) {
            throw new IllegalArgumentException("A 'Line 1' or 'Address' column is required.");
        }
        int cityColumn = columns.getOrDefault("city", -1);
        int stateColumn = columns.getOrDefault("state", -1);
        int zipColumn = columns.getOrDefault("zipcode", columns.getOrDefault("zip", -1));
        int hawbColumn = columns.getOrDefault("hawb", -1);
        int mawbColumn = columns.getOrDefault("mawb", -1);
        int dateColumn = columns.getOrDefault("manifestdate", -1);
        int driverColumn = columns.getOrDefault("drivers", -1);
        int nameColumn = columns.getOrDefault("name", -1);
        int serviceColumn = columns.getOrDefault("servicename", -1);
        int customerColumn = columns.getOrDefault("customer", -1);

        LinkedHashMap<String, RouteBuilder> routes = new LinkedHashMap<>();
        Set<String> excludedRoutes = new LinkedHashSet<>();
        for (int rowIndex = 1; rowIndex < rows.size(); rowIndex++) {
            List<String> row = rows.get(rowIndex);
            if (isBlank(row)) {
                continue;
            }
            String routeName = value(row, routeColumn).trim();
            String driver = value(row, driverColumn).trim();
            if (routeName.isEmpty()) {
                throw new IllegalArgumentException("Route Name is missing on spreadsheet row " + (rowIndex + 1) + ".");
            }
            String address = addressColumn >= 0
                    ? value(row, addressColumn).trim()
                    : joinAddress(value(row, lineColumn), value(row, cityColumn), value(row, stateColumn),
                            value(row, zipColumn));
            if (address.isEmpty()) {
                throw new IllegalArgumentException("Address is missing on spreadsheet row " + (rowIndex + 1) + ".");
            }
            String stopName = nameColumn < 0 ? "" : value(row, nameColumn).trim();
            String customer = value(row, customerColumn).trim();
            if (isExcludedDriver(driver)
                    || isExcludedRoute(routeName)
                    || isExcludedStop(address)
                    || isExcludedStop(stopName)) {
                excludedRoutes.add(routeName);
                continue;
            }

            RouteBuilder route = routes.computeIfAbsent(routeName, RouteBuilder::new);
            route.setDateIfMissing(value(row, dateColumn));
            route.setDriverIfMissing(driver);
            String normalizedAddress = normalize(address);
            String service = value(row, serviceColumn).trim();
            ShipmentReference shipment = new ShipmentReference(
                    value(row, hawbColumn).trim(), value(row, mawbColumn).trim(),
                    service.isBlank() ? "Unspecified" : service);
            StopBuilder stop = route.stops.get(normalizedAddress);
            if (stop == null) {
                route.stops.put(normalizedAddress, new StopBuilder(address, customer, stopName, service, shipment));
            } else {
                stop.shipmentCount++;
                stop.customers.add(customer.isEmpty() ? "Unspecified" : customer);
                stop.shipments.add(shipment);
                stop.serviceTypes.add(service.isEmpty() ? "Unspecified" : service);
                stop.nikeOverride = stop.nikeOverride || isNikeStop(stopName);
                stop.estimatedMinutes = Math.max(
                        stop.estimatedMinutes,
                        stopMinutes(stopName, service));
            }
        }
        excludedRoutes.forEach(routes::remove);

        List<RouteSummary> summaries = new ArrayList<>();
        for (RouteBuilder route : routes.values()) {
            List<StopSummary> stops = new ArrayList<>();
            int stopMinutes = 0;
            for (StopBuilder stop : route.stops.values()) {
                if (!stop.nikeOverride) {
                    stop.estimatedMinutes = stop.serviceTypes.stream()
                            .mapToInt(ManifestImporter::serviceMinutes)
                            .sum();
                }
                stops.add(new StopSummary(String.join(", ", stop.customers), stop.address,
                        String.join(", ", stop.serviceTypes),
                        stop.shipmentCount, stop.estimatedMinutes, List.copyOf(stop.shipments)));
                stopMinutes += stop.estimatedMinutes;
            }
            summaries.add(new RouteSummary(route.name, route.date, route.driver, stops, stopMinutes));
        }
        return List.copyOf(summaries);
    }

    /** Checks the normalized driver against the configured case/punctuation-insensitive exclusions. */
    private static boolean isExcludedDriver(String driver) {
        String normalizedDriver = normalizeIdentity(driver);
        return EXCLUDED_DRIVERS.stream()
                .map(ManifestImporter::normalizeIdentity)
                .anyMatch(excluded -> normalizedDriver.equals(excluded) || normalizedDriver.startsWith(excluded));
    }

    /** Checks an address or stop name against excluded stop keywords. */
    private static boolean isExcludedStop(String value) {
        String normalized = normalize(value);
        return EXCLUDED_STOP_KEYWORDS.stream()
                .map(ManifestImporter::normalize)
                .anyMatch(normalized::contains);
    }

    /** Excludes a route when its normalized name contains a configured keyword. */
    private static boolean isExcludedRoute(String routeName) {
        String normalized = normalize(routeName);
        return EXCLUDED_ROUTE_KEYWORDS.stream()
                .map(ManifestImporter::normalize)
                .anyMatch(normalized::contains);
    }

    /** Normalizes identity text and removes spaces for forgiving driver comparisons. */
    private static String normalizeIdentity(String value) {
        return normalize(value).replace(" ", "");
    }

    /** Parses UTF-8 CSV after repairing literal quotes such as unescaped inch marks. */
    private static List<List<String>> readCsv(Path path) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        String csv = escapeLiteralQuotes(Files.readString(path, StandardCharsets.UTF_8));
        try (Reader reader = new StringReader(csv);
                CSVParser parser = CSVFormat.DEFAULT.builder()
                        .setIgnoreSurroundingSpaces(true)
                        .get()
                        .parse(reader)) {
            for (CSVRecord record : parser) {
                rows.add(record.toList());
            }
        }
        return rows;
    }

    /** Escapes only embedded literal quotes while preserving true CSV field delimiters. */
    private static String escapeLiteralQuotes(String csv) {
        StringBuilder repaired = new StringBuilder(csv.length());
        boolean inQuotedField = false;
        boolean atFieldStart = true;

        for (int index = 0; index < csv.length(); index++) {
            char character = csv.charAt(index);
            if (character == '"') {
                if (!inQuotedField) {
                    if (atFieldStart) {
                        inQuotedField = true;
                    } else {
                        repaired.append('"');
                    }
                } else if (index + 1 < csv.length() && csv.charAt(index + 1) == '"') {
                    repaired.append(character);
                    repaired.append(csv.charAt(++index));
                    continue;
                } else if (isClosingQuote(csv, index)) {
                    inQuotedField = false;
                } else {
                    repaired.append('"');
                }
                repaired.append(character);
                atFieldStart = false;
            } else {
                repaired.append(character);
                if (!inQuotedField && (character == ',' || character == '\r' || character == '\n')) {
                    atFieldStart = true;
                } else if (!Character.isWhitespace(character)) {
                    atFieldStart = false;
                }
            }
        }
        return repaired.toString();
    }

    /** Determines whether a quote closes a field or should be treated as literal content. */
    private static boolean isClosingQuote(String csv, int quoteIndex) {
        int nextIndex = quoteIndex + 1;
        while (nextIndex < csv.length() && (csv.charAt(nextIndex) == ' ' || csv.charAt(nextIndex) == '\t')) {
            nextIndex++;
        }
        return nextIndex == csv.length() || csv.charAt(nextIndex) == ',' || csv.charAt(nextIndex) == '\r'
                || csv.charAt(nextIndex) == '\n';
    }

    /** Reads and formats every populated cell in the workbook's first sheet. */
    private static List<List<String>> readWorkbook(Path path) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();
        try (InputStream input = Files.newInputStream(path); Workbook workbook = WorkbookFactory.create(input)) {
            if (workbook.getNumberOfSheets() == 0) {
                throw new IllegalArgumentException("The workbook has no sheets.");
            }
            Sheet sheet = workbook.getSheetAt(0);
            for (Row row : sheet) {
                List<String> values = new ArrayList<>();
                for (int column = 0; column < row.getLastCellNum(); column++) {
                    values.add(formatter.formatCellValue(row.getCell(column)));
                }
                rows.add(values);
            }
        }
        return rows;
    }

    /** Builds a normalized header-to-column-index lookup. */
    private static Map<String, Integer> indexHeaders(List<String> headers) {
        Map<String, Integer> columns = new LinkedHashMap<>();
        for (int index = 0; index < headers.size(); index++) {
            columns.put(normalizeHeader(headers.get(index)), index);
        }
        return columns;
    }

    /** Returns a required column index or reports the missing manifest header. */
    private static int requireColumn(Map<String, Integer> columns, String name) {
        Integer index = columns.get(normalizeHeader(name));
        if (index == null) {
            throw new IllegalArgumentException("Required column '" + name + "' was not found.");
        }
        return index;
    }

    /** Safely reads a row cell and returns blank for absent optional columns. */
    private static String value(List<String> row, int index) {
        return index < 0 || index >= row.size() || row.get(index) == null ? "" : row.get(index);
    }

    /** Joins nonblank address components into one routable address string. */
    private static String joinAddress(String line, String city, String state, String zip) {
        return List.of(line, city, state, zip).stream()
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .reduce((first, second) -> first + ", " + second)
                .orElse("");
    }

    /** Normalizes text for duplicate-address and keyword comparisons. */
    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().replaceAll("\\s+", " ");
    }

    /** Looks up configured stop minutes, using the 25-minute fallback for unknown services. */
    static int serviceMinutes(String serviceType) {
        String normalizedService = serviceType.trim().toLowerCase(Locale.ROOT);
        return SERVICE_STOP_MINUTES.getOrDefault(normalizedService, DEFAULT_STOP_MINUTES + 10);
    }

    /** Applies the Nike 70-minute override before falling back to service timing. */
    private static int stopMinutes(String stopName, String serviceType) {
        return isNikeStop(stopName) ? NIKE_STOP_MINUTES : serviceMinutes(serviceType);
    }

    /** Detects Nike anywhere in a normalized stop name. */
    private static boolean isNikeStop(String stopName) {
        return normalize(stopName).contains("nike");
    }

    /** Removes spaces and punctuation from source header names. */
    private static String normalizeHeader(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Returns true when all cells in a row are blank. */
    private static boolean isBlank(List<String> row) {
        return row.stream().allMatch(value -> value == null || value.isBlank());
    }

    record RouteSummary(String name, String date, String driver, List<StopSummary> stops, int stopMinutes) {
    }

    record ShipmentReference(String hawb, String mawb, String serviceType) {
    }

    record StopSummary(String customer, String address, String serviceTypes, int shipmentCount, int estimatedMinutes,
            List<ShipmentReference> shipments) {
    }

    private static final class RouteBuilder {
        private final String name;
        private final LinkedHashMap<String, StopBuilder> stops = new LinkedHashMap<>();
        private String date = "";
        private String driver = "";

        /** Starts a mutable route accumulator in manifest order. */
        private RouteBuilder(String name) {
            this.name = name;
        }

        /** Retains the first nonblank route date. */
        private void setDateIfMissing(String value) {
            if (date.isEmpty() && !value.isBlank()) {
                date = value.trim();
            }
        }

        /** Retains the first nonblank route driver. */
        private void setDriverIfMissing(String value) {
            if (driver.isEmpty() && !value.isBlank()) {
                driver = value.trim();
            }
        }
    }

    private static final class StopBuilder {
        private final String address;
        private final Set<String> customers = new LinkedHashSet<>();
        private final Set<String> serviceTypes = new LinkedHashSet<>();
        private final List<ShipmentReference> shipments = new ArrayList<>();
        private int shipmentCount = 1;
        private int estimatedMinutes;
        private boolean nikeOverride;

        /**
         * Starts a stop accumulator with customer/service timing and the first shipment reference.
         */
        private StopBuilder(String address, String customer, String stopName, String serviceType,
                ShipmentReference shipment) {
            this.address = address;
            customers.add(customer.isEmpty() ? "Unspecified" : customer);
            String normalizedService = serviceType.isEmpty() ? "Unspecified" : serviceType;
            serviceTypes.add(normalizedService);
            nikeOverride = isNikeStop(stopName);
            estimatedMinutes = nikeOverride ? NIKE_STOP_MINUTES : serviceMinutes(normalizedService);
            shipments.add(shipment);
        }
    }
}