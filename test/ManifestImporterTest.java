import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManifestImporterTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void groupsDuplicateAddressesAndCountsOneEighteenMinuteStop() throws Exception {
        Path csv = temporaryDirectory.resolve("manifest.csv");
        Files.writeString(csv, """
                Route Name,Manifest Date,Drivers,Name,Line 1,City,State,Zipcode,Service Name,Special Instructions
                Route A,Mon Dec 07 2026,Driver 1,Stop One,10 Main St,Kenner,LA,70062,delivery,"leave at dock, ring bell"
                Route A,Mon Dec 07 2026,Driver 1,Stop Two, 10 MAIN ST ,Kenner,LA,70062,pickup,"two lines
                in this instruction"
                Route A,Mon Dec 07 2026,Driver 1,Stop Three,20 Oak Ave,Kenner,LA,70062,delivery,
                """);

        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(csv);

        assertEquals(1, routes.size());
        assertEquals(2, routes.get(0).stops().size());
        assertEquals(75, routes.get(0).stopMinutes());
        assertEquals(2, routes.get(0).stops().get(0).shipmentCount());
        assertEquals(50, routes.get(0).stops().get(0).estimatedMinutes());
    }

    @Test
    void requiresRouteNameColumn() throws Exception {
        Path csv = temporaryDirectory.resolve("bad-manifest.csv");
        Files.writeString(csv, "Address,Service Name\n10 Main St,delivery\n");

        assertThrows(IllegalArgumentException.class, () -> ManifestImporter.read(csv));
    }

    @Test
    void acceptsWhitespaceAfterQuotedCsvFields() throws Exception {
        Path csv = temporaryDirectory.resolve("manifest-with-spaces.csv");
        Files.writeString(csv, """
                Route Name,Line 1,City,State,Zipcode,Service Name,Special Instructions
                Route A,10 Main St,Kenner,LA,70062,delivery, "leave at dock"
                """);

        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(csv);

        assertEquals(1, routes.size());
        assertEquals("10 Main St, Kenner, LA, 70062", routes.get(0).stops().get(0).address());
    }

    @Test
    void acceptsUnescapedInchMarkInsideQuotedCsvField() throws Exception {
        Path csv = temporaryDirectory.resolve("manifest-with-inch-mark.csv");
        Files.writeString(csv, """
                Route Name,Line 1,Description
                "Route A","10 Main St","PLAYHOUSE, 72.9" X"
                """);

        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(csv);

        assertEquals(1, routes.size());
        assertEquals("10 Main St", routes.get(0).stops().get(0).address());
    }

    @Test
    void importsXlsxAndGroupsEquivalentAddresses() throws Exception {
        Path workbookPath = temporaryDirectory.resolve("manifest.xlsx");
        try (Workbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Manifest");
            String[] headers = { "Route Name", "Manifest Date", "Drivers", "Line 1", "City", "State", "Zipcode",
                    "Service Name" };
            String[][] records = {
                    headers,
                    { "Route B", "Mon Dec 07 2026", "Driver 2", "10 Main St", "Kenner", "LA", "70062", "delivery" },
                    { "Route B", "Mon Dec 07 2026", "Driver 2", " 10 MAIN ST ", "Kenner", "LA", "70062", "pickup" }
            };
            for (int rowIndex = 0; rowIndex < records.length; rowIndex++) {
                Row row = sheet.createRow(rowIndex);
                for (int columnIndex = 0; columnIndex < records[rowIndex].length; columnIndex++) {
                    row.createCell(columnIndex).setCellValue(records[rowIndex][columnIndex]);
                }
            }
            try (OutputStream output = Files.newOutputStream(workbookPath)) {
                workbook.write(output);
            }
        }

        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(workbookPath);

        assertEquals(1, routes.size());
        assertEquals(1, routes.get(0).stops().size());
        assertEquals(50, routes.get(0).stopMinutes());
        assertEquals(2, routes.get(0).stops().get(0).shipmentCount());
    }

    @Test
    void usesConfiguredServiceStopTimesCaseInsensitively() throws Exception {
        Path csv = temporaryDirectory.resolve("service-times.csv");
        Files.writeString(csv, """
                Route Name,Line 1,Service Name
                Route A,10 Main St,White Glove 2 Man
                Route A,20 Main St,delivery_no_signature
                Route A,30 Main St,2_MAN_DELIVERY
                Route A,40 Main St,Recovery Only
                """);

        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(csv);

        assertEquals(90, routes.get(0).stopMinutes());
        assertEquals(35, routes.get(0).stops().get(0).estimatedMinutes());
        assertEquals(15, routes.get(0).stops().get(1).estimatedMinutes());
        assertEquals(30, routes.get(0).stops().get(2).estimatedMinutes());
        assertEquals(10, routes.get(0).stops().get(3).estimatedMinutes());
    }

    @Test
    void excludesConfiguredDriversAndConventionCenterRoutes() throws Exception {
        Path csv = temporaryDirectory.resolve("exclusions.csv");
        Files.writeString(csv, """
                Route Name,Drivers,Name,Line 1,Service Name
                Keep Route,Driver One,Regular Stop,10 Main St,delivery_only
                Customer Pickup Route,CUSTOMER PICK UP,Excluded Stop,20 Main St,delivery_only
                Rocky Route,ROCKY M,Excluded Stop,30 Main St,delivery_only
                Leanne Route,Leanne Smith,Excluded Stop,40 Main St,delivery_only
                Address Route,Driver Two,Excluded Stop,900 Convention Center Blvd,delivery_only
                Name Route,Driver Three,New Orleans Convention Center,50 Main St,delivery_only
                Airport Recover / Transfer,Driver Four,Airport Stop,60 Main St,delivery_only
                General Airport Route,Driver Five,Other Stop,65 Main St,delivery_only
                Stacey Route,STACEY V,Excluded Stop,70 Main St,delivery_only
                Leanne Route,Leanne K,Excluded Stop,80 Main St,delivery_only
                Aimee Route,Aimee,Excluded Stop,90 Main St,delivery_only
                """);

        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(csv);

        assertEquals(1, routes.size());
        assertEquals("Keep Route", routes.get(0).name());
    }

    @Test
    void appliesNikeNameStopTimeOverride() throws Exception {
        Path csv = temporaryDirectory.resolve("nike-stop.csv");
        Files.writeString(csv, """
                Route Name,Name,Line 1,Service Name
                Route A,NIKE Distribution,10 Main St,delivery_only
                Route A,Nike Outlet,20 Main St,White Glove 2 Man
                """);

        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(csv);

        assertEquals(140, routes.get(0).stopMinutes());
        assertEquals(70, routes.get(0).stops().get(0).estimatedMinutes());
        assertEquals(70, routes.get(0).stops().get(1).estimatedMinutes());
    }

    @Test
    void preservesRevenueRevisionsInSQLiteHistory() throws Exception {
        Path manifest = temporaryDirectory.resolve("history-manifest.csv");
        Files.writeString(manifest, """
                Route Name,Drivers,Name,Customer,Line 1,HAWB,MAWB,Service Name
                Route A,Driver,Stop,Customer A,10 Main St,ABC123,MAWB1,delivery_only
                """);
        Path firstRevenue = temporaryDirectory.resolve("revenue-v1.csv");
        Files.writeString(firstRevenue, """
                HAWB,MAWB,Total Charges
                ABC123,MAWB1,$100.00
                """);
        Path secondRevenue = temporaryDirectory.resolve("revenue-v2.csv");
        Files.writeString(secondRevenue, """
                HAWB,MAWB,Total Charges
                ABC123,MAWB1,$125.00
                """);
        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(manifest);
        GoogleMapsRouter.RouteEstimate estimate = new GoogleMapsRouter.RouteEstimate(
                routes.get(0), "7 Test Depot, Kenner, LA 70062",
                routes.get(0).stops(),
                List.of(
                        new GoogleMapsRouter.LegEstimate("10 Main St", 1609, 600),
                        new GoogleMapsRouter.LegEstimate("Depot", 1609, 600)));
        RouteHistoryStore store = new RouteHistoryStore(temporaryDirectory.resolve("history.sqlite3"));
        LouisianaDieselPrice.Price diesel = new LouisianaDieselPrice.Price(
                5.0, "gallon", "DIESEL_RETAIL_STATE_LA_USD", "test", "2026-12-10");

        String manifestId = store.saveManifest(
                manifest, routes, List.of(estimate), diesel, "7 Test Depot, Kenner, LA 70062");
        String repeatedManifestId = store.saveManifest(
                manifest, routes, List.of(estimate), diesel, "7 Test Depot, Kenner, LA 70062");
        assertEquals(manifestId, repeatedManifestId);
        String differentOriginId = store.saveManifest(
                manifest, routes, List.of(estimate), diesel, "8 Different Depot, Kenner, LA 70062");
        assertNotEquals(manifestId, differentOriginId);
        store.saveRevenue(firstRevenue, manifestId, RevenueImporter.allocate(firstRevenue, routes));
        store.saveRevenue(firstRevenue, manifestId, RevenueImporter.allocate(firstRevenue, routes));
        store.saveRevenue(secondRevenue, manifestId, RevenueImporter.allocate(secondRevenue, routes));
        List<RouteHistoryStore.HistoricalShipment> history = store.loadHistoricalShipments();
        assertEquals(1, history.size());
        assertEquals(12500, history.get(0).revenueCents());
        assertEquals("ABC123 / MAWB1", history.get(0).shipmentReferences());
        List<RouteHistoryStore.HistoricalRoute> routeHistory = store.loadHistoricalRoutes();
        assertEquals(1, routeHistory.size());
        assertEquals("Driver", routeHistory.get(0).driverName());
        assertEquals(2, routeHistory.get(0).revenueRevision());
        assertEquals(12500, routeHistory.get(0).revenueCents());

        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + store.databasePath());
                ResultSet revisionCount = connection.createStatement().executeQuery(
                        "SELECT COUNT(*), MAX(revision_number) FROM revenue_imports");
                ResultSet allocations = connection.createStatement().executeQuery(
                        "SELECT amount_cents FROM stop_revenue_allocations ORDER BY amount_cents");
                ResultSet latestRevenue = connection.createStatement().executeQuery(
                        "SELECT revision_number, revenue_cents FROM latest_route_profitability");
                ResultSet routedStops = connection.createStatement().executeQuery(
                        "SELECT COUNT(*), MAX(distance_meters) FROM routed_stops");
                ResultSet manifestImports = connection.createStatement().executeQuery(
                        "SELECT COUNT(*) FROM manifest_imports")) {
            assertEquals(true, manifestImports.next());
            assertEquals(2, manifestImports.getInt(1));
            assertEquals(true, revisionCount.next());
            assertEquals(2, revisionCount.getInt(1));
            assertEquals(2, revisionCount.getInt(2));
            assertEquals(true, allocations.next());
            assertEquals(10000, allocations.getLong(1));
            assertEquals(true, allocations.next());
            assertEquals(12500, allocations.getLong(1));
            assertEquals(true, latestRevenue.next());
            assertEquals(2, latestRevenue.getInt(1));
            assertEquals(12500, latestRevenue.getLong(2));
            assertEquals(true, routedStops.next());
            assertEquals(2, routedStops.getInt(1));
            assertEquals(1609, routedStops.getLong(2));
        }
    }

    @Test
    void calculatesDriverMileageAndHourlyCost() {
        double cost = App.calculateDriverCost(1609, 3600, 5.0);

        assertEquals(25.874813033938024, cost, 0.000001);
    }

    @Test
    void allocatesRevenueOnceForDuplicatePickupAndDeliveryAtSameStop() throws Exception {
        Path manifest = temporaryDirectory.resolve("revenue-manifest.csv");
        Files.writeString(manifest, """
                Route Name,Drivers,Name,Line 1,HAWB,MAWB,Service Name
                Route A,Driver,Same Stop,10 Main St,ABC123,MAWB1,pickup_only
                Route A,Driver,Same Stop,10 Main St,ABC123,MAWB1,delivery_only
                """);
        Path revenueReport = temporaryDirectory.resolve("revenue.csv");
        Files.writeString(revenueReport, """
                HAWB,MAWB,Total Charges
                ABC123,MAWB1,"$100.25"
                """);

        List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(manifest);
        List<RevenueImporter.RouteRevenue> revenues = RevenueImporter.allocate(revenueReport, routes);

        assertEquals(100.25, revenues.get(0).amount().doubleValue(), 0.001);
        assertEquals(1, revenues.get(0).matchedShipments());
        assertEquals(0, revenues.get(0).unmatchedShipments());
    }

    @Test
    void usesHawbFallbackWhenManifestMawbIsMissingAndMatchIsUnique() throws Exception {
        Path manifest = temporaryDirectory.resolve("revenue-fallback-manifest.csv");
        Files.writeString(manifest, """
                Route Name,Drivers,Name,Line 1,HAWB,MAWB,Service Name
                Route A,Driver,Stop,10 Main St,ABC123,-,delivery_only
                """);
        Path revenueReport = temporaryDirectory.resolve("revenue-fallback.csv");
        Files.writeString(revenueReport, """
                HAWB,MAWB,Total Charges
                ABC123,MAWB1,$90.00
                """);

        List<RevenueImporter.RouteRevenue> revenues = RevenueImporter.allocate(
                revenueReport, ManifestImporter.read(manifest));

        assertEquals(90.0, revenues.get(0).amount().doubleValue(), 0.001);
        assertEquals(1, revenues.get(0).matchedShipments());
    }

    @Test
    void usesHighestAmountForDuplicateRevenueReportKey() throws Exception {
        Path manifest = temporaryDirectory.resolve("duplicate-revenue-key-manifest.csv");
        Files.writeString(manifest, """
                Route Name,Drivers,Name,Line 1,HAWB,MAWB,Service Name
                Route A,Driver,Stop,10 Main St,ABC123,MAWB1,delivery_only
                """);
        Path revenueReport = temporaryDirectory.resolve("duplicate-revenue-key.csv");
        Files.writeString(revenueReport, """
                HAWB,MAWB,Total Charges
                ABC123,MAWB1,$75.00
                ABC123,MAWB1,$90.00
                """);

        RevenueImporter.RouteRevenue revenue = RevenueImporter.allocate(
                revenueReport, ManifestImporter.read(manifest)).get(0);

        assertEquals(90.0, revenue.amount().doubleValue(), 0.001);
        assertTrue(revenue.warnings().isEmpty());
    }

    @Test
    void usesHighestAmountForDuplicateHawbOnlyFallback() throws Exception {
        Path manifest = temporaryDirectory.resolve("duplicate-fallback-revenue-manifest.csv");
        Files.writeString(manifest, """
                Route Name,Drivers,Name,Line 1,HAWB,MAWB,Service Name
                Route A,Driver,Stop,10 Main St,ABC123,-,delivery_only
                """);
        Path revenueReport = temporaryDirectory.resolve("duplicate-fallback-revenue.csv");
        Files.writeString(revenueReport, """
                HAWB,MAWB,Total Charges
                ABC123,MAWB1,$75.00
                ABC123,MAWB1,$90.00
                """);

        RevenueImporter.RouteRevenue revenue = RevenueImporter.allocate(
                revenueReport, ManifestImporter.read(manifest)).get(0);

        assertEquals(90.0, revenue.amount().doubleValue(), 0.001);
        assertTrue(revenue.warnings().isEmpty());
    }

    @Test
    void identifiesOnlyRoutesWithDuplicateRevenueMatches() throws Exception {
        Path manifest = temporaryDirectory.resolve("duplicate-route-revenue-manifest.csv");
        Files.writeString(manifest, """
                Route Name,Drivers,Name,Line 1,HAWB,MAWB,Service Name
                Route A,Driver,First Stop,10 Main St,SHARED,MAWB1,delivery_only
                Route B,Driver,Second Stop,20 Main St,SHARED,MAWB1,delivery_only
                Route C,Driver,Third Stop,30 Main St,UNIQUE,MAWB2,delivery_only
                """);
        Path revenueReport = temporaryDirectory.resolve("duplicate-route-revenue.csv");
        Files.writeString(revenueReport, """
                HAWB,MAWB,Total Charges
                SHARED,MAWB1,$90.00
                UNIQUE,MAWB2,$50.00
                """);

        List<RevenueImporter.RouteRevenue> revenues = RevenueImporter.allocate(
                revenueReport, ManifestImporter.read(manifest));

        String expectedWarning =
                "Revenue key SHARED/MAWB1 matched more than one route: Route A, Route B.";
        assertEquals(List.of(expectedWarning), revenues.get(0).warnings());
        assertEquals(List.of(expectedWarning), revenues.get(1).warnings());
        assertTrue(revenues.get(2).warnings().isEmpty());
    }

    @Test
    void estimatesMissingRevenueFromServiceMedian() throws Exception {
        Path manifest = temporaryDirectory.resolve("estimated-revenue-manifest.csv");
        Files.writeString(manifest, """
                Route Name,Drivers,Name,Line 1,HAWB,MAWB,Service Name
                Route A,Driver,Missing Revenue,10 Main St,NOTFOUND,-,delivery_only
                """);
        Path revenueReport = temporaryDirectory.resolve("estimated-revenue.csv");
        Files.writeString(revenueReport, """
                HAWB,MAWB,Total Charges
                OTHER,MAWB1,$50.00
                """);

        RevenueImporter.RouteRevenue revenue = RevenueImporter.allocate(
                revenueReport, ManifestImporter.read(manifest)).get(0);

        assertEquals(109.80, revenue.amount().doubleValue(), 0.001);
        assertEquals(1, revenue.unmatchedShipments());
        assertEquals(1, revenue.stops().get(0).estimatedShipments());
    }
}