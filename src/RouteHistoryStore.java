import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.ArrayList;

final class RouteHistoryStore {
    private static final int SCHEMA_VERSION = 2;
    private final Path databasePath;

    /** Opens a local database and ensures the versioned schema exists. */
    RouteHistoryStore(Path databasePath) throws SQLException {
        this.databasePath = databasePath;
        try {
            Files.createDirectories(databasePath.toAbsolutePath().getParent());
        } catch (Exception exception) {
            throw new SQLException("Could not create history directory: " + databasePath.getParent(), exception);
        }
        initializeSchema();
    }

    /** Opens the default user-data database or the folder supplied by SURE_LOGIX_DATA_DIR. */
    static RouteHistoryStore forUserData() throws SQLException {
        String configuredDirectory = System.getenv("SURE_LOGIX_DATA_DIR");
        Path directory = configuredDirectory == null || configuredDirectory.isBlank()
                ? Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize()
                        .getParent()
                        .resolve("data")
                : Path.of(configuredDirectory);
        return new RouteHistoryStore(directory.resolve("history.sqlite3"));
    }

    /**
     * Stores one manifest, its normalized route/stop/shipment data, Google legs, and rate snapshot
     * in a single transaction.
     */
    String saveManifest(
            Path sourcePath,
            List<ManifestImporter.RouteSummary> routes,
            List<GoogleMapsRouter.RouteEstimate> routeEstimates,
            LouisianaDieselPrice.Price dieselPrice,
            String originAddress) throws SQLException {
        String importId = uuid();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                String sourceHash = sha256(sourcePath);
                String existingImportId = existingManifestImport(connection, sourceHash, originAddress);
                if (existingImportId != null) {
                    connection.commit();
                    return existingImportId;
                }
                insertManifestImport(connection, importId, sourcePath, sourceHash, dieselPrice, originAddress);
                for (int routeIndex = 0; routeIndex < routes.size(); routeIndex++) {
                    GoogleMapsRouter.RouteEstimate estimate = routeIndex < routeEstimates.size()
                            ? routeEstimates.get(routeIndex)
                            : null;
                    insertRoute(connection, importId, routeIndex, routes.get(routeIndex),
                            estimate,
                            dieselPrice);
                }
                connection.commit();
                return importId;
            } catch (Exception exception) {
                connection.rollback();
                if (exception instanceof SQLException sqlException) {
                    throw sqlException;
                }
                throw new SQLException("Could not save manifest history", exception);
            }
        }
    }

    /** Appends a new revenue revision for an existing manifest without modifying older allocations. */
    String saveRevenue(Path sourcePath, String manifestImportId,
            List<RevenueImporter.RouteRevenue> routeRevenues) throws SQLException {
        String revenueImportId = uuid();
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                String persistedRevenueImportId = insertRevenueImport(
                        connection, revenueImportId, manifestImportId, sourcePath);
                if (!persistedRevenueImportId.equals(revenueImportId)) {
                    connection.commit();
                    return persistedRevenueImportId;
                }
                List<String> routeIds = routeIds(connection, manifestImportId);
                if (routeIds.size() != routeRevenues.size()) {
                    throw new SQLException("Stored route count does not match the imported revenue count.");
                }
                for (int routeIndex = 0; routeIndex < routeIds.size(); routeIndex++) {
                    insertRouteRevenue(connection, revenueImportId, routeIds.get(routeIndex),
                            routeRevenues.get(routeIndex));
                }
                connection.commit();
                return revenueImportId;
            } catch (Exception exception) {
                connection.rollback();
                if (exception instanceof SQLException sqlException) {
                    throw sqlException;
                }
                throw new SQLException("Could not save revenue revision", exception);
            }
        }
    }

    /** Returns the local database path for diagnostics and tests. */
    Path databasePath() {
        return databasePath;
    }

    /** Loads every persisted customer stop using the latest revenue revision for each manifest. */
    List<HistoricalShipment> loadHistoricalShipments() throws SQLException {
        List<HistoricalShipment> shipments = new ArrayList<>();
        String sql = """
                SELECT
                    routed.customer,
                    routed.destination_address,
                    routed.service_types,
                    routed.shipment_count,
                    routed.estimated_stop_minutes,
                    routed.distance_meters,
                    routed.duration_seconds,
                    routed.cost_cents,
                    COALESCE((
                        SELECT SUM(allocation.amount_cents)
                        FROM routed_stop_sources source
                        JOIN stop_revenue_allocations allocation
                          ON allocation.stop_id = source.manifest_stop_id
                         AND allocation.revenue_import_id = latest_revenue.id
                        WHERE source.routed_stop_id = routed.id
                    ), 0) AS revenue_cents,
                    COALESCE((
                        SELECT SUM(allocation.matched_shipments)
                        FROM routed_stop_sources source
                        JOIN stop_revenue_allocations allocation
                          ON allocation.stop_id = source.manifest_stop_id
                         AND allocation.revenue_import_id = latest_revenue.id
                        WHERE source.routed_stop_id = routed.id
                    ), 0) AS matched_shipments,
                    COALESCE((
                        SELECT SUM(allocation.unmatched_shipments)
                        FROM routed_stop_sources source
                        JOIN stop_revenue_allocations allocation
                          ON allocation.stop_id = source.manifest_stop_id
                         AND allocation.revenue_import_id = latest_revenue.id
                        WHERE source.routed_stop_id = routed.id
                    ), 0) AS unmatched_shipments,
                    COALESCE((
                        SELECT SUM(allocation.estimated_shipments)
                        FROM routed_stop_sources source
                        JOIN stop_revenue_allocations allocation
                          ON allocation.stop_id = source.manifest_stop_id
                         AND allocation.revenue_import_id = latest_revenue.id
                        WHERE source.routed_stop_id = routed.id
                    ), 0) AS estimated_shipments,
                    COALESCE((
                        SELECT GROUP_CONCAT(
                            COALESCE(shipment.hawb, '-') || ' / ' ||
                            COALESCE(NULLIF(shipment.mawb, ''), '-'),
                            ', '
                        )
                        FROM routed_stop_sources source
                        JOIN shipments shipment ON shipment.stop_id = source.manifest_stop_id
                        WHERE source.routed_stop_id = routed.id
                    ), '-') AS shipment_references
                FROM routed_stops routed
                JOIN routes route ON route.id = routed.route_id
                JOIN latest_revenue_imports latest_revenue
                  ON latest_revenue.manifest_import_id = route.manifest_import_id
                ORDER BY latest_revenue.imported_at, route.route_ordinal, routed.stop_ordinal
                """;
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet results = statement.executeQuery()) {
            while (results.next()) {
                Long costCents = results.getObject("cost_cents") == null ? null : results.getLong("cost_cents");
                shipments.add(new HistoricalShipment(
                        results.getString("customer"),
                        results.getString("destination_address"),
                        results.getString("shipment_references"),
                        results.getString("service_types"),
                        results.getInt("shipment_count"),
                        results.getInt("estimated_stop_minutes"),
                        results.getLong("distance_meters"),
                        results.getLong("duration_seconds"),
                        costCents,
                        results.getLong("revenue_cents"),
                        results.getInt("matched_shipments"),
                        results.getInt("unmatched_shipments"),
                        results.getInt("estimated_shipments")));
            }
        }
        return shipments;
    }

    record HistoricalShipment(
            String customer,
            String address,
            String shipmentReferences,
            String serviceTypes,
            int shipmentCount,
            int estimatedStopMinutes,
            long distanceMeters,
            long durationSeconds,
            Long costCents,
            long revenueCents,
            int matchedShipments,
            int unmatchedShipments,
            int estimatedShipments) {
    }

    /** Loads one row per historical route using its latest stored revenue revision. */
    List<HistoricalRoute> loadHistoricalRoutes() throws SQLException {
        List<HistoricalRoute> routes = new ArrayList<>();
        String sql = """
                SELECT
                    route.id,
                    route.route_name,
                    route.manifest_date,
                    route.driver_name,
                    calculation.distance_meters,
                    calculation.drive_seconds,
                    calculation.stop_minutes,
                    calculation.total_seconds,
                    calculation.cost_cents,
                    COALESCE((SELECT COUNT(*) FROM routed_stops WHERE route_id = route.id), 0) AS stop_count,
                    revenue.revenue_cents,
                    revenue.profit_cents,
                    revenue.matched_shipments,
                    revenue.unmatched_shipments,
                    revenue.estimated_shipments,
                    revenue_import.revision_number,
                    revenue_import.imported_at
                FROM latest_route_profitability revenue
                JOIN routes route ON route.id = revenue.route_id
                JOIN latest_revenue_imports revenue_import
                  ON revenue_import.manifest_import_id = revenue.manifest_import_id
                LEFT JOIN route_calculations calculation ON calculation.route_id = route.id
                ORDER BY revenue_import.imported_at, route.route_ordinal
                """;
        try (Connection connection = open();
                PreparedStatement statement = connection.prepareStatement(sql);
                ResultSet results = statement.executeQuery()) {
            while (results.next()) {
                routes.add(new HistoricalRoute(
                        results.getString("id"),
                        results.getString("route_name"),
                        results.getString("manifest_date"),
                        results.getString("driver_name"),
                        results.getLong("distance_meters"),
                        results.getLong("drive_seconds"),
                        results.getInt("stop_minutes"),
                        results.getLong("total_seconds"),
                        results.getObject("cost_cents") == null ? null : results.getLong("cost_cents"),
                        results.getInt("stop_count"),
                        results.getLong("revenue_cents"),
                        results.getObject("profit_cents") == null ? null : results.getLong("profit_cents"),
                        results.getInt("matched_shipments"),
                        results.getInt("unmatched_shipments"),
                        results.getInt("estimated_shipments"),
                        results.getInt("revision_number"),
                        results.getString("imported_at")));
            }
        }
        return routes;
    }

    record HistoricalRoute(
            String routeId,
            String routeName,
            String manifestDate,
            String driverName,
            long distanceMeters,
            long driveSeconds,
            int stopMinutes,
            long totalSeconds,
            Long costCents,
            int stopCount,
            long revenueCents,
            Long profitCents,
            int matchedShipments,
            int unmatchedShipments,
            int estimatedShipments,
            int revenueRevision,
            String importedAt) {
    }

    /** Opens a connection with foreign keys, WAL mode, and a bounded lock wait. */
    private Connection open() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = 5000");
            statement.execute("PRAGMA journal_mode = WAL");
        }
        return connection;
    }

    /** Creates the portable relational schema, indexes, latest-revision views, and migration marker. */
    private void initializeSchema() throws SQLException {
        try (Connection connection = open(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS schema_migrations (
                        version INTEGER PRIMARY KEY,
                        applied_at TEXT NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS manifest_imports (
                        id TEXT PRIMARY KEY,
                        source_filename TEXT NOT NULL,
                        source_sha256 TEXT NOT NULL,
                        imported_at TEXT NOT NULL,
                        diesel_price_per_gallon REAL,
                        diesel_source TEXT,
                        diesel_updated_at TEXT,
                        miles_per_gallon REAL NOT NULL,
                        vehicle_cost_per_mile REAL NOT NULL,
                        driver_cost_per_hour REAL NOT NULL,
                        origin_address TEXT
                    )
                    """);
            try {
                statement.executeUpdate("ALTER TABLE manifest_imports ADD COLUMN origin_address TEXT");
            } catch (SQLException exception) {
                if (!exception.getMessage().contains("duplicate column name")) {
                    throw exception;
                }
            }
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS routes (
                        id TEXT PRIMARY KEY,
                        manifest_import_id TEXT NOT NULL REFERENCES manifest_imports(id),
                        route_ordinal INTEGER NOT NULL,
                        route_name TEXT NOT NULL,
                        manifest_date TEXT,
                        driver_name TEXT,
                        UNIQUE (manifest_import_id, route_ordinal)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS manifest_stops (
                        id TEXT PRIMARY KEY,
                        route_id TEXT NOT NULL REFERENCES routes(id),
                        stop_ordinal INTEGER NOT NULL,
                        customer TEXT,
                        address TEXT NOT NULL,
                        service_types TEXT,
                        shipment_count INTEGER NOT NULL,
                        estimated_stop_minutes INTEGER NOT NULL,
                        UNIQUE (route_id, stop_ordinal)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS shipments (
                        id TEXT PRIMARY KEY,
                        stop_id TEXT NOT NULL REFERENCES manifest_stops(id),
                        shipment_ordinal INTEGER NOT NULL,
                        hawb TEXT,
                        mawb TEXT,
                        service_type TEXT,
                        UNIQUE (stop_id, shipment_ordinal)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS route_legs (
                        id TEXT PRIMARY KEY,
                        route_id TEXT NOT NULL REFERENCES routes(id),
                        leg_ordinal INTEGER NOT NULL,
                        destination_address TEXT NOT NULL,
                        distance_meters INTEGER NOT NULL,
                        duration_seconds INTEGER NOT NULL,
                        UNIQUE (route_id, leg_ordinal)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS route_calculations (
                        route_id TEXT PRIMARY KEY REFERENCES routes(id),
                        distance_meters INTEGER NOT NULL,
                        drive_seconds INTEGER NOT NULL,
                        stop_minutes INTEGER NOT NULL,
                        total_seconds INTEGER NOT NULL,
                        cost_cents INTEGER,
                        calculation_version INTEGER NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS routed_stops (
                        id TEXT PRIMARY KEY,
                        route_id TEXT NOT NULL REFERENCES routes(id),
                        stop_ordinal INTEGER NOT NULL,
                        customer TEXT,
                        destination_address TEXT NOT NULL,
                        service_types TEXT,
                        shipment_count INTEGER NOT NULL,
                        estimated_stop_minutes INTEGER NOT NULL,
                        distance_meters INTEGER NOT NULL,
                        duration_seconds INTEGER NOT NULL,
                        cost_cents INTEGER,
                        UNIQUE (route_id, stop_ordinal)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS routed_stop_sources (
                        routed_stop_id TEXT NOT NULL REFERENCES routed_stops(id),
                        manifest_stop_id TEXT NOT NULL REFERENCES manifest_stops(id),
                        PRIMARY KEY (routed_stop_id, manifest_stop_id)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS revenue_imports (
                        id TEXT PRIMARY KEY,
                        manifest_import_id TEXT NOT NULL REFERENCES manifest_imports(id),
                        source_filename TEXT NOT NULL,
                        source_sha256 TEXT NOT NULL,
                        imported_at TEXT NOT NULL,
                        revision_number INTEGER NOT NULL,
                        UNIQUE (manifest_import_id, revision_number)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS stop_revenue_allocations (
                        id TEXT PRIMARY KEY,
                        revenue_import_id TEXT NOT NULL REFERENCES revenue_imports(id),
                        stop_id TEXT NOT NULL REFERENCES manifest_stops(id),
                        amount_cents INTEGER NOT NULL,
                        matched_shipments INTEGER NOT NULL,
                        unmatched_shipments INTEGER NOT NULL,
                        estimated_shipments INTEGER NOT NULL,
                        UNIQUE (revenue_import_id, stop_id)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS route_revenue_summaries (
                        revenue_import_id TEXT NOT NULL REFERENCES revenue_imports(id),
                        route_id TEXT NOT NULL REFERENCES routes(id),
                        revenue_cents INTEGER NOT NULL,
                        matched_shipments INTEGER NOT NULL,
                        unmatched_shipments INTEGER NOT NULL,
                        estimated_shipments INTEGER NOT NULL,
                        profit_cents INTEGER,
                        PRIMARY KEY (revenue_import_id, route_id)
                    )
                    """);
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_shipments_identifiers ON shipments(hawb, mawb)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_routes_driver ON routes(driver_name)");
            statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_revenue_imports_latest "
                    + "ON revenue_imports(manifest_import_id, revision_number)");
            statement.executeUpdate("""
                    CREATE VIEW IF NOT EXISTS latest_revenue_imports AS
                    SELECT current.*
                    FROM revenue_imports current
                    WHERE NOT EXISTS (
                        SELECT 1
                        FROM revenue_imports newer
                        WHERE newer.manifest_import_id = current.manifest_import_id
                          AND newer.revision_number > current.revision_number
                    )
                    """);
            statement.executeUpdate("""
                    CREATE VIEW IF NOT EXISTS latest_route_profitability AS
                    SELECT
                        imports.id AS manifest_import_id,
                        routes.id AS route_id,
                        routes.route_name,
                        routes.manifest_date,
                        routes.driver_name,
                        revenue.revenue_cents,
                        revenue.profit_cents,
                        revenue.matched_shipments,
                        revenue.unmatched_shipments,
                        revenue.estimated_shipments,
                        revenue_import.revision_number
                    FROM manifest_imports imports
                    JOIN routes ON routes.manifest_import_id = imports.id
                    JOIN latest_revenue_imports revenue_import
                      ON revenue_import.manifest_import_id = imports.id
                    JOIN route_revenue_summaries revenue
                      ON revenue.revenue_import_id = revenue_import.id
                     AND revenue.route_id = routes.id
                    """);
            try (PreparedStatement migration = connection.prepareStatement(
                    "INSERT OR IGNORE INTO schema_migrations(version, applied_at) VALUES (?, ?)")) {
                migration.setInt(1, SCHEMA_VERSION);
                migration.setString(2, Instant.now().toString());
                migration.executeUpdate();
            }
            connection.commit();
        }
    }

    /** Inserts the source-file identity and all pricing assumptions for one manifest. */
    private void insertManifestImport(Connection connection, String importId, Path sourcePath,
            String sourceHash, LouisianaDieselPrice.Price dieselPrice, String originAddress) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO manifest_imports (
                    id, source_filename, source_sha256, imported_at, diesel_price_per_gallon,
                    diesel_source, diesel_updated_at, miles_per_gallon, vehicle_cost_per_mile,
                    driver_cost_per_hour, origin_address
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            statement.setString(1, importId);
            statement.setString(2, sourcePath.getFileName().toString());
            statement.setString(3, sourceHash);
            statement.setString(4, Instant.now().toString());
            setNullableDouble(statement, 5, dieselPrice == null ? null : dieselPrice.pricePerGallon());
            statement.setString(6, dieselPrice == null ? null : dieselPrice.source());
            statement.setString(7, dieselPrice == null ? null : dieselPrice.updatedAt());
            statement.setDouble(8, CostModel.TRUCK_MILES_PER_GALLON);
            statement.setDouble(9, CostModel.VEHICLE_COST_PER_MILE);
            statement.setDouble(10, CostModel.DRIVER_COST_PER_HOUR);
            statement.setString(11, originAddress);
            statement.executeUpdate();
        }
    }

    /** Persists a route, its manifest stops, Google legs, and calculated route totals. */
    private void insertRoute(Connection connection, String importId, int routeOrdinal,
            ManifestImporter.RouteSummary route, GoogleMapsRouter.RouteEstimate estimate,
            LouisianaDieselPrice.Price dieselPrice) throws SQLException {
        String routeId = uuid();
        execute(connection, """
                INSERT INTO routes(id, manifest_import_id, route_ordinal, route_name, manifest_date, driver_name)
                VALUES (?, ?, ?, ?, ?, ?)
                """, routeId, importId, routeOrdinal, route.name(), route.date(), route.driver());

        List<ManifestImporter.StopSummary> routeStops = route.stops();
        List<String> manifestStopIds = new java.util.ArrayList<>();
        for (int stopOrdinal = 0; stopOrdinal < routeStops.size(); stopOrdinal++) {
            manifestStopIds.add(insertStop(connection, routeId, stopOrdinal, routeStops.get(stopOrdinal)));
        }
        if (estimate == null) {
            return;
        }
        for (int legOrdinal = 0; legOrdinal < estimate.legs().size(); legOrdinal++) {
            GoogleMapsRouter.LegEstimate leg = estimate.legs().get(legOrdinal);
            execute(connection, """
                    INSERT INTO route_legs(
                        id, route_id, leg_ordinal, destination_address, distance_meters, duration_seconds
                    ) VALUES (?, ?, ?, ?, ?, ?)
                    """, uuid(), routeId, legOrdinal, leg.destinationAddress(),
                    leg.distanceMeters(), leg.durationSeconds());
        }
        for (int stopOrdinal = 0; stopOrdinal < estimate.stops().size(); stopOrdinal++) {
            ManifestImporter.StopSummary routedStop = estimate.stops().get(stopOrdinal);
            String routedStopId = uuid();
            GoogleMapsRouter.LegEstimate leg = stopOrdinal < estimate.legs().size()
                    ? estimate.legs().get(stopOrdinal)
                    : null;
            if (leg == null) {
                continue;
            }
            Long stopCostCents = dieselPrice == null ? null : Math.round(calculateCost(
                    leg.distanceMeters(),
                    leg.durationSeconds() + routedStop.estimatedMinutes() * 60L,
                    dieselPrice.pricePerGallon()) * 100);
            execute(connection, """
                    INSERT INTO routed_stops(
                        id, route_id, stop_ordinal, customer, destination_address, service_types,
                        shipment_count, estimated_stop_minutes, distance_meters, duration_seconds, cost_cents
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, routedStopId, routeId, stopOrdinal, routedStop.customer(), routedStop.address(),
                    routedStop.serviceTypes(), routedStop.shipmentCount(), routedStop.estimatedMinutes(),
                    leg.distanceMeters(), leg.durationSeconds(), stopCostCents);
            for (int sourceIndex = 0; sourceIndex < routeStops.size(); sourceIndex++) {
                ManifestImporter.StopSummary sourceStop = routeStops.get(sourceIndex);
                boolean matches = sourceStop.address().equals(routedStop.address())
                        || sourceStop.shipments().stream().anyMatch(routedStop.shipments()::contains);
                if (matches) {
                    execute(connection, """
                            INSERT OR IGNORE INTO routed_stop_sources(routed_stop_id, manifest_stop_id)
                            VALUES (?, ?)
                            """, routedStopId, manifestStopIds.get(sourceIndex));
                }
            }
        }
        long totalSeconds = estimate.totalDurationSeconds() + route.stopMinutes() * 60L;
        Long costCents = dieselPrice == null ? null
                : Math.round(calculateCost(estimate.totalDistanceMeters(), totalSeconds,
                        dieselPrice.pricePerGallon()) * 100);
        execute(connection, """
                INSERT INTO route_calculations(
                    route_id, distance_meters, drive_seconds, stop_minutes, total_seconds,
                    cost_cents, calculation_version
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """, routeId, estimate.totalDistanceMeters(), estimate.totalDurationSeconds(),
                route.stopMinutes(), totalSeconds, costCents, SCHEMA_VERSION);
    }

    /** Persists a normalized stop and every source shipment reference attached to it. */
    private String insertStop(Connection connection, String routeId, int stopOrdinal,
            ManifestImporter.StopSummary stop) throws SQLException {
        String stopId = uuid();
        execute(connection, """
                INSERT INTO manifest_stops(
                    id, route_id, stop_ordinal, customer, address, service_types,
                    shipment_count, estimated_stop_minutes
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, stopId, routeId, stopOrdinal, stop.customer(), stop.address(), stop.serviceTypes(),
                stop.shipmentCount(), stop.estimatedMinutes());
        for (int shipmentOrdinal = 0; shipmentOrdinal < stop.shipments().size(); shipmentOrdinal++) {
            ManifestImporter.ShipmentReference shipment = stop.shipments().get(shipmentOrdinal);
            execute(connection, """
                    INSERT INTO shipments(
                        id, stop_id, shipment_ordinal, hawb, mawb, service_type
                    ) VALUES (?, ?, ?, ?, ?, ?)
                    """, uuid(), stopId, shipmentOrdinal, shipment.hawb(), shipment.mawb(),
                    shipment.serviceType());
        }
        return stopId;
    }

    /** Inserts a monotonically numbered revenue revision tied to one manifest import. */
    private String insertRevenueImport(Connection connection, String revenueImportId,
            String manifestImportId, Path sourcePath) throws SQLException {
        String sourceHash = sha256(sourcePath);
        String existingRevenueImportId = existingRevenueImport(connection, manifestImportId, sourceHash);
        if (existingRevenueImportId != null) {
            return existingRevenueImportId;
        }
        int revision;
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT COALESCE(MAX(revision_number), 0) + 1
                FROM revenue_imports
                WHERE manifest_import_id = ?
                """)) {
            statement.setString(1, manifestImportId);
            try (ResultSet results = statement.executeQuery()) {
                results.next();
                revision = results.getInt(1);
            }
        }
        execute(connection, """
                INSERT INTO revenue_imports(
                    id, manifest_import_id, source_filename, source_sha256, imported_at, revision_number
                ) VALUES (?, ?, ?, ?, ?, ?)
                """, revenueImportId, manifestImportId, sourcePath.getFileName().toString(),
                sourceHash, Instant.now().toString(), revision);
        return revenueImportId;
    }

    /** Stores stop-level revenue allocations plus the route's revenue/profit summary. */
    private void insertRouteRevenue(Connection connection, String revenueImportId, String routeId,
            RevenueImporter.RouteRevenue routeRevenue) throws SQLException {
        List<String> stopIds = stopIds(connection, routeId);
        if (stopIds.size() != routeRevenue.stops().size()) {
            throw new SQLException("Stored stop count does not match the imported revenue allocation.");
        }
        for (int stopIndex = 0; stopIndex < stopIds.size(); stopIndex++) {
            RevenueImporter.StopRevenue stopRevenue = routeRevenue.stops().get(stopIndex);
            execute(connection, """
                    INSERT INTO stop_revenue_allocations(
                        id, revenue_import_id, stop_id, amount_cents, matched_shipments,
                        unmatched_shipments, estimated_shipments
                    ) VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, uuid(), revenueImportId, stopIds.get(stopIndex), moneyToCents(stopRevenue.amount()),
                    stopRevenue.matchedShipments(), stopRevenue.unmatchedShipments(),
                    stopRevenue.estimatedShipments());
        }
        Long costCents = routeCostCents(connection, routeId);
        execute(connection, """
                INSERT INTO route_revenue_summaries(
                    revenue_import_id, route_id, revenue_cents, matched_shipments,
                    unmatched_shipments, estimated_shipments, profit_cents
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """, revenueImportId, routeId, moneyToCents(routeRevenue.amount()),
                routeRevenue.matchedShipments(), routeRevenue.unmatchedShipments(),
                routeRevenue.estimatedShipments(),
                costCents == null ? null : moneyToCents(routeRevenue.amount()) - costCents);
    }

    /** Returns stored route IDs in manifest order. */
    private static List<String> routeIds(Connection connection, String manifestImportId) throws SQLException {
        return ids(connection, "SELECT id FROM routes WHERE manifest_import_id = ? ORDER BY route_ordinal",
                manifestImportId);
    }

    private static String existingManifestImport(Connection connection, String sourceHash, String originAddress)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                """
                SELECT id FROM manifest_imports
                WHERE source_sha256 = ? AND origin_address = ?
                ORDER BY imported_at DESC LIMIT 1
                """)) {
            statement.setString(1, sourceHash);
            statement.setString(2, originAddress);
            try (ResultSet results = statement.executeQuery()) {
                return results.next() ? results.getString(1) : null;
            }
        }
    }

    private static String existingRevenueImport(Connection connection, String manifestImportId,
            String sourceHash) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT id
                FROM revenue_imports
                WHERE manifest_import_id = ? AND source_sha256 = ?
                ORDER BY revision_number DESC
                LIMIT 1
                """)) {
            statement.setString(1, manifestImportId);
            statement.setString(2, sourceHash);
            try (ResultSet results = statement.executeQuery()) {
                return results.next() ? results.getString(1) : null;
            }
        }
    }

    /** Returns stored stop IDs in route order. */
    private static List<String> stopIds(Connection connection, String routeId) throws SQLException {
        return ids(connection, "SELECT id FROM manifest_stops WHERE route_id = ? ORDER BY stop_ordinal", routeId);
    }

    /** Executes a one-parameter ordered ID query. */
    private static List<String> ids(Connection connection, String sql, String parameter) throws SQLException {
        java.util.ArrayList<String> ids = new java.util.ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, parameter);
            try (ResultSet results = statement.executeQuery()) {
                while (results.next()) {
                    ids.add(results.getString(1));
                }
            }
        }
        return ids;
    }

    /** Reads a route's saved cost, or null when diesel/routing did not produce a cost. */
    private static Long routeCostCents(Connection connection, String routeId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT cost_cents FROM route_calculations WHERE route_id = ?")) {
            statement.setString(1, routeId);
            try (ResultSet results = statement.executeQuery()) {
                if (!results.next()) {
                    return null;
                }
                long value = results.getLong(1);
                return results.wasNull() ? null : value;
            }
        }
    }

    /** Reproduces the application cost formula for durable snapshot values. */
    private static double calculateCost(long distanceMeters, long totalSeconds, double dieselPrice) {
        return CostModel.calculate(distanceMeters, totalSeconds, dieselPrice);
    }

    /** Converts money to integer cents using commercial half-up rounding. */
    private static long moneyToCents(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2)
                .longValueExact();
    }

    /** Executes one prepared insert while preserving null values safely. */
    private static void execute(Connection connection, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) {
                Object value = values[index];
                if (value == null) {
                    statement.setObject(index + 1, null);
                } else {
                    statement.setObject(index + 1, value);
                }
            }
            statement.executeUpdate();
        }
    }

    /** Binds either a nullable Double or SQL NULL. */
    private static void setNullableDouble(PreparedStatement statement, int index, Double value)
            throws SQLException {
        if (value == null) {
            statement.setObject(index, null);
        } else {
            statement.setDouble(index, value);
        }
    }

    /** Streams a source file into a SHA-256 checksum without loading it into memory. */
    private static String sha256(Path path) throws SQLException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(path)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, count);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception exception) {
            throw new SQLException("Could not hash source file: " + path.getFileName(), exception);
        }
    }

    /** Generates IDs that can migrate directly to PostgreSQL UUID columns later. */
    private static String uuid() {
        return UUID.randomUUID().toString();
    }
}
