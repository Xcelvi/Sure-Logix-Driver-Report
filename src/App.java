import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.datatransfer.DataFlavor;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JComboBox;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;

public class App extends JFrame {
    private static final Color INK = new Color(34, 45, 43);
    private static final Color MUTED = new Color(104, 119, 113);
    private static final Color GREEN = new Color(35, 105, 78);
    private static final Color CANVAS = new Color(245, 247, 244);
    private static final double TRUCK_MILES_PER_GALLON = 8.0;
    private static final double VEHICLE_COST_PER_MILE = 0.25;
    private static final double DRIVER_COST_PER_HOUR = 25.0;

    private final DefaultTableModel tableModel = new DefaultTableModel(
            new Object[] { "Route", "Date", "Driver", "Stops", "Stop time", "Miles", "Drive time", "Total time",
                    "Revenue", "Cost", "Profit", "All profitable stops" },
            0) {
        /** Keeps route report cells read-only. */
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel stopTableModel = new DefaultTableModel(
            new Object[] { "Customer", "Address", "HAWB / MAWB", "Service type(s)", "Records", "Stop time",
                    "Drive distance", "Drive time", "Revenue", "Profit" }, 0) {
        /** Keeps route stop cells read-only. */
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel customerTableModel = new DefaultTableModel(
            new Object[] { "Customer", "Cost", "Revenue", "Estimated profit" }, 0) {
        /** Keeps customer summary cells read-only. */
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel customerShipmentTableModel = new DefaultTableModel(
            new Object[] { "Customer", "Address", "HAWB / MAWB", "Service type(s)", "Records", "Stop time",
                    "Drive distance", "Drive time", "Revenue", "Profit" }, 0) {
        /** Keeps customer shipment cells read-only. */
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable routeTable = new JTable(tableModel);
    private final JTable stopsTable = new JTable(stopTableModel);
    private final JTable customerTable = new JTable(customerTableModel);
    private final JTable customerShipmentTable = new JTable(customerShipmentTableModel);
    private final JButton importRevenueButton = new JButton("Import revenue");
    private final JComboBox<String> financialSortMode = new JComboBox<>(
            new String[] { "Amount", "Status / Color" });
    private final JLabel statusLabel = new JLabel("Drop a manifest here or choose a file to begin.");
    private final JLabel totalsLabel = new JLabel("No manifest loaded");
    private List<ManifestImporter.RouteSummary> loadedRoutes = List.of();
    private List<GoogleMapsRouter.RouteEstimate> routeEstimates = List.of();
    private List<RevenueImporter.RouteRevenue> routeRevenues = List.of();
    private LouisianaDieselPrice.Price currentDieselPrice;
    private Map<String, List<CustomerShipment>> customerShipmentsByName = new HashMap<>();

    /** Builds the Swing UI, configures sorting/colors, and connects route/customer selections. */
    public App() {
        super("Route Profitability Estimator");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(1060, 620));
        setSize(1220, 720);
        setLocationRelativeTo(null);
        getContentPane().setBackground(CANVAS);

        JPanel page = new JPanel(new BorderLayout(0, 18));
        page.setBackground(CANVAS);
        page.setBorder(BorderFactory.createEmptyBorder(24, 28, 22, 28));
        setContentPane(page);

        JPanel header = new JPanel(new BorderLayout(12, 12));
        header.setOpaque(false);
        JLabel title = new JLabel("Route review");
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 26));
        title.setForeground(INK);
        JLabel subtitle = new JLabel("Planned route estimates");
        subtitle.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        subtitle.setForeground(MUTED);
        JPanel headings = new JPanel(new BorderLayout(0, 5));
        headings.setOpaque(false);
        headings.add(title, BorderLayout.NORTH);
        headings.add(subtitle, BorderLayout.CENTER);

        JButton importButton = new JButton("Import manifest");
        importButton.setBackground(GREEN);
        importButton.setForeground(Color.WHITE);
        importButton.setFocusPainted(false);
        importButton.setBorder(BorderFactory.createEmptyBorder(10, 16, 10, 16));
        importButton.addActionListener(event -> chooseFile());
        importRevenueButton.setEnabled(false);
        importRevenueButton.setFocusPainted(false);
        importRevenueButton.addActionListener(event -> chooseRevenueFile());
        financialSortMode.addActionListener(event -> {
            resortFinancialTables();
        });
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        actions.setOpaque(false);
        actions.add(new JLabel("Financial sort:"));
        actions.add(financialSortMode);
        actions.add(importButton);
        actions.add(importRevenueButton);
        header.add(headings, BorderLayout.CENTER);
        header.add(actions, BorderLayout.EAST);
        page.add(header, BorderLayout.NORTH);

        styleTable(routeTable);
        styleTable(stopsTable);
        styleTable(customerTable);
        styleTable(customerShipmentTable);
        configureSorters();
        configureFinancialCellColors();
        customerTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && customerTable.getSelectedRow() >= 0) {
                int modelRow = customerTable.convertRowIndexToModel(customerTable.getSelectedRow());
                showCustomerShipments((String) customerTableModel.getValueAt(modelRow, 0));
            }
        });
        routeTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && routeTable.getSelectedRow() >= 0) {
                showStops(routeTable.convertRowIndexToModel(routeTable.getSelectedRow()));
            }
        });
        JScrollPane routeScroll = new JScrollPane(routeTable);
        routeScroll.setBorder(BorderFactory.createTitledBorder("Routes"));
        JScrollPane stopsScroll = new JScrollPane(stopsTable);
        stopsScroll.setBorder(BorderFactory.createTitledBorder("Stops in selected route"));
        JSplitPane tables = new JSplitPane(JSplitPane.VERTICAL_SPLIT, routeScroll, stopsScroll);
        tables.setResizeWeight(0.52);
        tables.setContinuousLayout(true);
        JScrollPane customerScroll = new JScrollPane(customerTable);
        customerScroll.setBorder(BorderFactory.createTitledBorder("Customer profitability"));
        JScrollPane customerShipmentScroll = new JScrollPane(customerShipmentTable);
        customerShipmentScroll.setBorder(BorderFactory.createTitledBorder("Shipments for selected customer"));
        JSplitPane customerTables = new JSplitPane(JSplitPane.VERTICAL_SPLIT, customerScroll, customerShipmentScroll);
        customerTables.setResizeWeight(0.45);
        customerTables.setContinuousLayout(true);
        JTabbedPane reports = new JTabbedPane();
        reports.addTab("Routes", tables);
        reports.addTab("Customers", customerTables);

        JPanel center = new JPanel(new BorderLayout(0, 12));
        center.setOpaque(false);
        JPanel dropArea = new JPanel(new BorderLayout(0, 5));
        dropArea.setBackground(Color.WHITE);
        dropArea.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(198, 213, 202)),
                BorderFactory.createEmptyBorder(14, 16, 14, 16)));
        JLabel dropTitle = new JLabel("Manifest file", SwingConstants.LEFT);
        dropTitle.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        dropTitle.setForeground(INK);
        statusLabel.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        statusLabel.setForeground(MUTED);
        dropArea.add(dropTitle, BorderLayout.NORTH);
        dropArea.add(statusLabel, BorderLayout.CENTER);
        dropArea.setTransferHandler(new FileDropHandler());
        center.add(dropArea, BorderLayout.NORTH);
        center.add(reports, BorderLayout.CENTER);

        totalsLabel.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        totalsLabel.setForeground(MUTED);
        page.add(center, BorderLayout.CENTER);
        page.add(totalsLabel, BorderLayout.SOUTH);
    }

    /** Opens a chooser for a CSV or XLSX route manifest. */
    private void chooseFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Manifest files (CSV, XLSX)", "csv", "xlsx"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            loadManifest(chooser.getSelectedFile().toPath());
        }
    }

    /** Loads one manifest without a companion revenue file. */
    private void loadManifest(Path path) {
        loadManifest(path, null);
    }

    /**
     * Parses and routes a manifest on a worker thread, fetching diesel once for the sheet.
     * UI state remains usable when Google or fuel APIs are unavailable.
     */
    private void loadManifest(Path path, Path revenuePathToLoadAfterward) {
        statusLabel.setText("Reading " + path.getFileName() + " and calculating routes...");
        new SwingWorker<ImportResult, Void>() {
            /** Performs file parsing and both external API calls away from the Swing UI thread. */
            @Override
            protected ImportResult doInBackground() throws Exception {
                List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(path);
                LouisianaDieselPrice.Price dieselPrice = null;
                String dieselError = null;
                try {
                    dieselPrice = LouisianaDieselPrice.fromEnvironment().fetch();
                } catch (IllegalStateException | IOException | InterruptedException exception) {
                    if (exception instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    dieselError = exception.getMessage();
                }
                List<GoogleMapsRouter.RouteEstimate> estimates = List.of();
                String routingError = null;
                try {
                    GoogleMapsRouter router = GoogleMapsRouter.fromEnvironment();
                    List<GoogleMapsRouter.RouteEstimate> calculated = new ArrayList<>();
                    for (ManifestImporter.RouteSummary route : routes) {
                        calculated.add(router.calculate(route));
                    }
                    estimates = List.copyOf(calculated);
                } catch (IllegalStateException | IOException | InterruptedException exception) {
                    if (exception instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    routingError = exception.getMessage();
                }
                return new ImportResult(routes, estimates, dieselPrice, routingError, dieselError);
            }

            /** Publishes parsed routes, calculations, warnings, and totals to the UI. */
            @Override
            protected void done() {
                try {
                    ImportResult result = get();
                    List<ManifestImporter.RouteSummary> routes = result.routes();
                    loadedRoutes = routes;
                    routeEstimates = result.routeEstimates();
                    currentDieselPrice = result.dieselPrice();
                    routeRevenues = List.of();
                    customerTableModel.setRowCount(0);
                    customerShipmentTableModel.setRowCount(0);
                    customerShipmentsByName.clear();
                    importRevenueButton.setEnabled(!routes.isEmpty());
                    tableModel.setRowCount(0);
                    stopTableModel.setRowCount(0);
                    int totalStops = 0;
                    int totalStopMinutes = 0;
                    long totalDistanceMeters = 0;
                    long totalDriveSeconds = 0;
                    double totalDriverCost = 0;
                    for (int routeIndex = 0; routeIndex < routes.size(); routeIndex++) {
                        ManifestImporter.RouteSummary route = routes.get(routeIndex);
                        GoogleMapsRouter.RouteEstimate estimate = routeIndex < routeEstimates.size()
                                ? routeEstimates.get(routeIndex)
                                : null;
                        List<ManifestImporter.StopSummary> displayStops = estimate == null
                                ? route.stops()
                                : estimate.stops();
                        int routeStopMinutes = estimate == null
                                ? route.stopMinutes()
                                : estimate.stops().stream().mapToInt(ManifestImporter.StopSummary::estimatedMinutes)
                                        .sum();
                        totalStops += displayStops.size();
                        totalStopMinutes += routeStopMinutes;
                        if (estimate != null) {
                            totalDistanceMeters += estimate.totalDistanceMeters();
                            totalDriveSeconds += estimate.totalDurationSeconds();
                            if (result.dieselPrice() != null) {
                                totalDriverCost += calculateDriverCost(
                                        estimate.totalDistanceMeters(),
                                        estimate.totalDurationSeconds() + routeStopMinutes * 60L,
                                        result.dieselPrice().pricePerGallon());
                            }
                        }
                        tableModel.addRow(new Object[] {
                                route.name(), route.date(), route.driver(), displayStops.size(),
                                SortableNumber.of(routeStopMinutes, formatMinutes(routeStopMinutes)),
                                SortableNumber.pendingOr(estimate == null, estimate == null
                                        ? 0
                                        : estimate.totalDistanceMeters(),
                                        estimate == null ? "Pending" : formatMiles(estimate.totalDistanceMeters())),
                                SortableNumber.pendingOr(estimate == null, estimate == null
                                        ? 0
                                        : estimate.totalDurationSeconds(),
                                        estimate == null ? "Pending" : formatDuration(estimate.totalDurationSeconds())),
                                SortableNumber.pendingOr(estimate == null, estimate == null
                                        ? 0
                                        : estimate.totalDurationSeconds() + routeStopMinutes * 60L,
                                        estimate == null ? "Pending"
                                                : formatDuration(estimate.totalDurationSeconds()
                                                        + routeStopMinutes * 60L)),
                                FinancialValue.pending(1),
                                SortableNumber.pendingOr(estimate == null || result.dieselPrice() == null,
                                        estimate == null || result.dieselPrice() == null ? 0
                                                : Math.round(calculateDriverCost(
                                                        estimate.totalDistanceMeters(),
                                                        estimate.totalDurationSeconds() + routeStopMinutes * 60L,
                                                        result.dieselPrice().pricePerGallon()) * 100),
                                        estimate == null || result.dieselPrice() == null ? "Pending"
                                                : formatMoney(calculateDriverCost(
                                                        estimate.totalDistanceMeters(),
                                                        estimate.totalDurationSeconds() + routeStopMinutes * 60L,
                                                        result.dieselPrice().pricePerGallon()))),
                                FinancialValue.pending(1),
                                CheckValue.pending()
                        });
                    }
                    String routingSummary = routeEstimates.isEmpty()
                            ? "Driving pending"
                            : formatMiles(totalDistanceMeters) + " driving  |  "
                                    + formatDuration(totalDriveSeconds) + " drive time";
                    if (result.routingError() == null) {
                        statusLabel.setText(path.getFileName() + " loaded");
                    } else {
                        statusLabel.setText(path.getFileName() + " loaded; routing unavailable: "
                                + result.routingError());
                    }
                    if (result.dieselError() != null) {
                        statusLabel.setText(statusLabel.getText() + "; fuel pricing unavailable: "
                                + result.dieselError());
                    }
                    totalsLabel.setText(routes.size() + " routes  |  " + totalStops + " stops  |  "
                            + formatMinutes(totalStopMinutes) + " estimated stop time  |  " + routingSummary
                            + (routeEstimates.isEmpty() ? ""
                                    : "  |  " + formatDuration(totalDriveSeconds + totalStopMinutes * 60L)
                                            + " total time"
                                            + "  |  " + (result.dieselPrice() == null
                                                    ? "Fuel cost unavailable"
                                                    : formatMoney(totalDriverCost) + " driver and fuel cost"
                                                            + "  |  Diesel $" + String.format(
                                                                    Locale.US, "%.4f",
                                                                    result.dieselPrice().pricePerGallon()) + "/gal"))
                            + "  |  Revenue and profit pending");
                    if (!routes.isEmpty()) {
                        routeTable.setRowSelectionInterval(0, 0);
                    }
                    updateCustomerReport();
                    if (revenuePathToLoadAfterward != null && importRevenueButton.isEnabled()) {
                        loadRevenue(revenuePathToLoadAfterward);
                    }
                } catch (Exception exception) {
                    statusLabel.setText("Could not load " + path.getFileName());
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    JOptionPane.showMessageDialog(App.this, cause.getMessage(), "Manifest import failed",
                            JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    /** Opens a chooser for the HAWB/MAWB revenue report. */
    private void chooseRevenueFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Revenue reports (CSV)", "csv"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            loadRevenue(chooser.getSelectedFile().toPath());
        }
    }

    /** Matches a revenue report to the loaded manifest and refreshes all profitability views. */
    private void loadRevenue(Path path) {
        statusLabel.setText("Matching revenue from " + path.getFileName() + "...");
        importRevenueButton.setEnabled(false);
        List<ManifestImporter.RouteSummary> routesSnapshot = List.copyOf(loadedRoutes);
        new SwingWorker<List<RevenueImporter.RouteRevenue>, Void>() {
            /** Allocates revenue for the saved route snapshot off the Swing UI thread. */
            @Override
            protected List<RevenueImporter.RouteRevenue> doInBackground() throws Exception {
                return RevenueImporter.allocate(path, routesSnapshot);
            }

            /** Applies revenue/profit results and reports match warnings or import errors. */
            @Override
            protected void done() {
                try {
                    routeRevenues = get();
                    applyRouteRevenue();
                    updateCustomerReport();
                    RevenueSummary summary = summarizeRevenue(routeRevenues);
                    statusLabel.setText(path.getFileName() + " loaded  |  "
                            + summary.matched() + " shipments matched  |  "
                            + summary.unmatched() + " unmatched");
                    if (!routeRevenues.stream().allMatch(revenue -> revenue.warnings().isEmpty())) {
                        JOptionPane.showMessageDialog(App.this,
                                routeRevenues.stream()
                                        .flatMap(revenue -> revenue.warnings().stream())
                                        .distinct()
                                        .limit(20)
                                        .reduce((first, next) -> first + "\n" + next)
                                        .orElse("Review ambiguous revenue matches."),
                                "Revenue match warnings",
                                JOptionPane.WARNING_MESSAGE);
                    }
                } catch (Exception exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    statusLabel.setText("Could not load " + path.getFileName());
                    JOptionPane.showMessageDialog(App.this, cause.getMessage(), "Revenue import failed",
                            JOptionPane.ERROR_MESSAGE);
                } finally {
                    importRevenueButton.setEnabled(!loadedRoutes.isEmpty());
                }
            }
        }.execute();
    }

    /** Writes route revenue/profit into the table and calculates the per-stop profitability check. */
    private void applyRouteRevenue() {
        for (int routeIndex = 0; routeIndex < routeRevenues.size() && routeIndex < tableModel.getRowCount();
                routeIndex++) {
            RevenueImporter.RouteRevenue routeRevenue = routeRevenues.get(routeIndex);
            BigDecimal amount = routeRevenue.amount();
            Object costValue = tableModel.getValueAt(routeIndex, 9);
            tableModel.setValueAt(FinancialValue.of(
                    amount.multiply(BigDecimal.valueOf(100)).longValue(),
                    formatMoney(amount.doubleValue())
                            + (routeRevenue.estimatedShipments() > 0 ? " (est.)" : ""),
                    routeRevenue.unmatchedShipments() == 0 ? FinancialStatus.POSITIVE : FinancialStatus.WARNING,
                    routeRevenue.unmatchedShipments() == 0 ? 1 : 0), routeIndex, 8);
            if (costValue instanceof SortableNumber cost && !cost.pending()) {
                long profitCents = amount.multiply(BigDecimal.valueOf(100)).longValue() - cost.value();
                tableModel.setValueAt(FinancialValue.of(
                        profitCents,
                        formatMoney(profitCents / 100.0)
                                + (routeRevenue.estimatedShipments() > 0 ? " (est.)" : ""),
                        routeRevenue.unmatchedShipments() > 0
                                ? FinancialStatus.WARNING
                                : profitCents >= 0 ? FinancialStatus.POSITIVE : FinancialStatus.NEGATIVE,
                        profitCents >= 0 ? 1 : 0),
                        routeIndex, 10);
            }
            tableModel.setValueAt(calculateRouteStopCheck(routeIndex), routeIndex, 11);
        }
    }

    /**
     * Checks matched stops for negative profitability, ignoring stops with estimated revenue.
     * Returns Pending when routing, fuel, or revenue data is insufficient.
     */
    private CheckValue calculateRouteStopCheck(int routeIndex) {
        if (routeIndex >= routeRevenues.size()
                || routeIndex >= routeEstimates.size()
                || currentDieselPrice == null) {
            return CheckValue.pending();
        }
        List<ManifestImporter.StopSummary> stops = routeEstimates.get(routeIndex).stops();
        RevenueImporter.RouteRevenue routeRevenue = routeRevenues.get(routeIndex);
        int evaluated = 0;
        int unprofitable = 0;
        for (int stopIndex = 0; stopIndex < stops.size(); stopIndex++) {
            ManifestImporter.StopSummary stop = stops.get(stopIndex);
            RevenueImporter.StopRevenue stopRevenue = routeRevenue.findStop(stop);
            if (stopRevenue.unmatchedShipments() > 0
                    || stopRevenue.matchedShipments() == 0
                    || stopIndex >= routeEstimates.get(routeIndex).legs().size()) {
                continue;
            }
            evaluated++;
            GoogleMapsRouter.LegEstimate leg = routeEstimates.get(routeIndex).legs().get(stopIndex);
            long stopTotalSeconds = leg.durationSeconds() + stop.estimatedMinutes() * 60L;
            double stopCost = calculateDriverCost(
                    leg.distanceMeters(), stopTotalSeconds, currentDieselPrice.pricePerGallon());
            if (stopRevenue.amount().doubleValue() - stopCost < 0) {
                unprofitable++;
            }
        }
        if (evaluated == 0) {
            return CheckValue.pending();
        }
        return CheckValue.of(unprofitable == 0, evaluated, unprofitable);
    }

    /** Totals matched and unmatched shipment counts for status reporting. */
    private static RevenueSummary summarizeRevenue(List<RevenueImporter.RouteRevenue> revenues) {
        int matched = revenues.stream().mapToInt(RevenueImporter.RouteRevenue::matchedShipments).sum();
        int unmatched = revenues.stream().mapToInt(RevenueImporter.RouteRevenue::unmatchedShipments).sum();
        return new RevenueSummary(matched, unmatched);
    }

    /** Populates detailed stop rows for the selected route, including the depot return leg. */
    private void showStops(int routeIndex) {
        stopTableModel.setRowCount(0);
        if (routeIndex >= loadedRoutes.size()) {
            return;
        }
        GoogleMapsRouter.RouteEstimate estimate = routeIndex < routeEstimates.size()
                ? routeEstimates.get(routeIndex)
                : null;
        List<ManifestImporter.StopSummary> stops = estimate == null
                ? loadedRoutes.get(routeIndex).stops()
                : estimate.stops();
        for (int stopIndex = 0; stopIndex < stops.size(); stopIndex++) {
            ManifestImporter.StopSummary stop = stops.get(stopIndex);
            GoogleMapsRouter.LegEstimate leg = estimate == null ? null : estimate.legs().get(stopIndex);
            RevenueImporter.StopRevenue stopRevenue = routeIndex < routeRevenues.size()
                    ? routeRevenues.get(routeIndex).findStop(stop)
                    : null;
            FinancialValue stopRevenueValue = stopRevenue == null
                    ? FinancialValue.pending(1)
                    : FinancialValue.of(
                            stopRevenue.amount().multiply(BigDecimal.valueOf(100)).longValue(),
                            formatMoney(stopRevenue.amount().doubleValue())
                                    + (stopRevenue.estimatedShipments() > 0 ? " (est.)" : ""),
                            stopRevenue.unmatchedShipments() == 0
                                    ? FinancialStatus.POSITIVE
                                    : FinancialStatus.WARNING,
                            stopRevenue.unmatchedShipments() == 0 ? 1 : 0);
            FinancialValue stopProfitValue = calculateStopProfit(stop, leg, stopRevenue);
            stopTableModel.addRow(new Object[] {
                    stop.customer(), stop.address(), formatShipmentReferences(stop.shipments()), stop.serviceTypes(),
                    SortableNumber.of(stop.shipmentCount(),
                            Integer.toString(stop.shipmentCount())),
                    SortableNumber.of(stop.estimatedMinutes(), formatMinutes(stop.estimatedMinutes())),
                    SortableNumber.pendingOr(leg == null, leg == null ? 0 : leg.distanceMeters(),
                            leg == null ? "Pending" : formatMiles(leg.distanceMeters())),
                    SortableNumber.pendingOr(leg == null, leg == null ? 0 : leg.durationSeconds(),
                            leg == null ? "Pending" : formatDuration(leg.durationSeconds())),
                    stopRevenueValue,
                    stopProfitValue
            });
        }
        if (estimate != null && !estimate.legs().isEmpty()) {
            GoogleMapsRouter.LegEstimate returnLeg = estimate.legs().get(estimate.legs().size() - 1);
            stopTableModel.addRow(new Object[] {
                    "Depot", "Return to " + GoogleMapsRouter.DEPOT_ADDRESS, "", "Depot return",
                    SortableNumber.pendingValue(), SortableNumber.pendingValue(),
                    SortableNumber.of(returnLeg.distanceMeters(), formatMiles(returnLeg.distanceMeters())),
                    SortableNumber.of(returnLeg.durationSeconds(), formatDuration(returnLeg.durationSeconds())),
                    FinancialValue.pending(1),
                    FinancialValue.pending(1)
            });
        }
    }

    /** Applies shared table styling and enables header sorting. */
    private static void styleTable(JTable table) {
        table.setAutoCreateRowSorter(true);
        table.setRowHeight(32);
        table.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        table.setForeground(INK);
        table.setGridColor(new Color(225, 231, 226));
        table.setFillsViewportHeight(true);
        table.getTableHeader().setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        table.getTableHeader().setForeground(INK);
        table.getTableHeader().setBackground(new Color(235, 240, 235));
    }

    /** Installs numeric and financial-status comparators for every report table. */
    private void configureSorters() {
        TableRowSorter<DefaultTableModel> routeSorter = new TableRowSorter<>(tableModel);
        Comparator<SortableNumber> numericComparator = SortableNumber::compareTo;
        routeSorter.setComparator(4, numericComparator);
        routeSorter.setComparator(5, numericComparator);
        routeSorter.setComparator(6, numericComparator);
        routeSorter.setComparator(7, numericComparator);
        routeSorter.setComparator(8,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        routeSorter.setComparator(9, numericComparator);
        routeSorter.setComparator(10,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        routeSorter.setComparator(11, (left, right) -> ((CheckValue) left).compareTo((CheckValue) right));
        routeTable.setRowSorter(routeSorter);

        TableRowSorter<DefaultTableModel> stopSorter = new TableRowSorter<>(stopTableModel);
        stopSorter.setComparator(4, numericComparator);
        stopSorter.setComparator(5, numericComparator);
        stopSorter.setComparator(6, numericComparator);
        stopSorter.setComparator(7, numericComparator);
        stopSorter.setComparator(8,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        stopSorter.setComparator(9,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        stopsTable.setRowSorter(stopSorter);

        TableRowSorter<DefaultTableModel> customerSorter = new TableRowSorter<>(customerTableModel);
        customerSorter.setComparator(1, numericComparator);
        customerSorter.setComparator(2,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        customerSorter.setComparator(3,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        customerTable.setRowSorter(customerSorter);

        TableRowSorter<DefaultTableModel> customerShipmentSorter =
                new TableRowSorter<>(customerShipmentTableModel);
        customerShipmentSorter.setComparator(4, numericComparator);
        customerShipmentSorter.setComparator(5, numericComparator);
        customerShipmentSorter.setComparator(6, numericComparator);
        customerShipmentSorter.setComparator(7, numericComparator);
        customerShipmentSorter.setComparator(8,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        customerShipmentSorter.setComparator(9,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        customerShipmentTable.setRowSorter(customerShipmentSorter);
    }

    /**
     * Compares financial cells by amount, or by status first when Status / Color mode is active.
     */
    private int compareFinancial(FinancialValue left, FinancialValue right) {
        if ("Status / Color".equals(financialSortMode.getSelectedItem())
                && left.sortPriority() != right.sortPriority()) {
            return Integer.compare(left.sortPriority(), right.sortPriority());
        }
        int amountComparison = Long.compare(left.value(), right.value());
        if (amountComparison != 0) {
            return amountComparison;
        }
        return left.display().compareTo(right.display());
    }

    @SuppressWarnings("unchecked")
    /** Forces all financial tables to re-sort after the selected sort mode changes. */
    private void resortFinancialTables() {
        if (routeTable.getRowSorter() instanceof TableRowSorter<?> routeSorter) {
            ((TableRowSorter<DefaultTableModel>) routeSorter).allRowsChanged();
        }
        if (stopsTable.getRowSorter() instanceof TableRowSorter<?> stopSorter) {
            ((TableRowSorter<DefaultTableModel>) stopSorter).allRowsChanged();
        }
        if (customerTable.getRowSorter() instanceof TableRowSorter<?> customerSorter) {
            ((TableRowSorter<DefaultTableModel>) customerSorter).allRowsChanged();
        }
        if (customerShipmentTable.getRowSorter() instanceof TableRowSorter<?> shipmentSorter) {
            ((TableRowSorter<DefaultTableModel>) shipmentSorter).allRowsChanged();
        }
    }

    /** Colors matched, estimated, negative, and pending financial values consistently. */
    private void configureFinancialCellColors() {
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            /** Colors a financial/check cell from its model status while preserving selection styling. */
            @Override
            public java.awt.Component getTableCellRendererComponent(
                    JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                java.awt.Component component = super.getTableCellRendererComponent(
                        table, value, isSelected, hasFocus, row, column);
                if (!isSelected) {
                    component.setForeground(value instanceof FinancialValue financial
                            ? switch (financial.status()) {
                                case POSITIVE -> new Color(24, 112, 67);
                                case WARNING -> new Color(196, 142, 0);
                                case NEGATIVE -> new Color(185, 46, 46);
                                case PENDING -> INK;
                            }
                            : value instanceof CheckValue check
                                    ? check.available() ? (check.passed()
                                            ? new Color(24, 112, 67)
                                            : new Color(185, 46, 46))
                                            : INK
                                    : INK);
                }
                return component;
            }
        };
        routeTable.getColumnModel().getColumn(8).setCellRenderer(renderer);
        routeTable.getColumnModel().getColumn(10).setCellRenderer(renderer);
        routeTable.getColumnModel().getColumn(11).setCellRenderer(renderer);
        stopsTable.getColumnModel().getColumn(8).setCellRenderer(renderer);
        stopsTable.getColumnModel().getColumn(9).setCellRenderer(renderer);
        customerTable.getColumnModel().getColumn(2).setCellRenderer(renderer);
        customerTable.getColumnModel().getColumn(3).setCellRenderer(renderer);
        customerShipmentTable.getColumnModel().getColumn(8).setCellRenderer(renderer);
        customerShipmentTable.getColumnModel().getColumn(9).setCellRenderer(renderer);
    }

    /**
     * Aggregates stop cost/revenue by customer and indexes each customer's shipment rows
     * in a HashMap for fast detail-table lookup.
     */
    private void updateCustomerReport() {
        customerTableModel.setRowCount(0);
        customerShipmentTableModel.setRowCount(0);
        customerShipmentsByName = new HashMap<>();
        Map<String, CustomerTotals> totalsByCustomer = new LinkedHashMap<>();
        for (int routeIndex = 0; routeIndex < routeEstimates.size(); routeIndex++) {
            GoogleMapsRouter.RouteEstimate estimate = routeEstimates.get(routeIndex);
            RevenueImporter.RouteRevenue routeRevenue = routeIndex < routeRevenues.size()
                    ? routeRevenues.get(routeIndex)
                    : null;
            for (int stopIndex = 0; stopIndex < estimate.stops().size(); stopIndex++) {
                ManifestImporter.StopSummary stop = estimate.stops().get(stopIndex);
                GoogleMapsRouter.LegEstimate leg = stopIndex < estimate.legs().size()
                        ? estimate.legs().get(stopIndex)
                        : null;
                RevenueImporter.StopRevenue stopRevenue = routeRevenue == null
                        ? null
                        : routeRevenue.findStop(stop);
                CustomerTotals totals = totalsByCustomer.computeIfAbsent(
                        stop.customer(), ignored -> new CustomerTotals());
                totals.addStop(stop, leg, stopRevenue, currentDieselPrice);
                customerShipmentsByName
                        .computeIfAbsent(stop.customer(), ignored -> new ArrayList<>())
                        .add(new CustomerShipment(stop, leg, stopRevenue));
            }
        }
        totalsByCustomer.forEach((customer, totals) -> customerTableModel.addRow(new Object[] {
                customer,
                SortableNumber.pendingOr(!totals.hasCompleteCost, totals.costCents,
                        totals.hasCompleteCost ? formatMoney(totals.costCents / 100.0) : "Pending"),
                totals.hasRevenue
                        ? FinancialValue.of(
                                totals.revenueCents,
                                formatMoney(totals.revenueCents / 100.0)
                                        + (totals.hasEstimatedRevenue ? " (est.)" : ""),
                                totals.hasEstimatedRevenue ? FinancialStatus.WARNING : FinancialStatus.POSITIVE,
                                totals.hasEstimatedRevenue ? 0 : 1)
                        : FinancialValue.pending(1),
                totals.hasRevenue && totals.hasCompleteCost
                        ? FinancialValue.of(
                                totals.profitCents(),
                                formatMoney(totals.profitCents() / 100.0)
                                        + (totals.hasEstimatedRevenue ? " (est.)" : ""),
                                totals.hasEstimatedRevenue
                                        ? FinancialStatus.WARNING
                                        : totals.profitCents() >= 0
                                                ? FinancialStatus.POSITIVE
                                                : FinancialStatus.NEGATIVE,
                                totals.profitCents() >= 0 ? 1 : 0)
                        : FinancialValue.pending(1)
        }));
        if (!totalsByCustomer.isEmpty() && customerTable.getRowCount() > 0) {
            customerTable.setRowSelectionInterval(0, 0);
        }
    }

    /** Populates the bottom customer tab with the selected customer's indexed shipment rows. */
    private void showCustomerShipments(String customer) {
        customerShipmentTableModel.setRowCount(0);
        for (CustomerShipment shipment : customerShipmentsByName.getOrDefault(customer, List.of())) {
            ManifestImporter.StopSummary stop = shipment.stop();
            GoogleMapsRouter.LegEstimate leg = shipment.leg();
            RevenueImporter.StopRevenue stopRevenue = shipment.revenue();
            FinancialValue revenueValue = stopRevenue == null
                    ? FinancialValue.pending(1)
                    : FinancialValue.of(
                            stopRevenue.amount().multiply(BigDecimal.valueOf(100)).longValue(),
                            formatMoney(stopRevenue.amount().doubleValue())
                                    + (stopRevenue.estimatedShipments() > 0 ? " (est.)" : ""),
                            stopRevenue.unmatchedShipments() == 0
                                    ? FinancialStatus.POSITIVE
                                    : FinancialStatus.WARNING,
                            stopRevenue.unmatchedShipments() == 0 ? 1 : 0);
            customerShipmentTableModel.addRow(new Object[] {
                    stop.customer(), stop.address(), formatShipmentReferences(stop.shipments()), stop.serviceTypes(),
                    SortableNumber.of(stop.shipmentCount(), Integer.toString(stop.shipmentCount())),
                    SortableNumber.of(stop.estimatedMinutes(), formatMinutes(stop.estimatedMinutes())),
                    SortableNumber.pendingOr(leg == null, leg == null ? 0 : leg.distanceMeters(),
                            leg == null ? "Pending" : formatMiles(leg.distanceMeters())),
                    SortableNumber.pendingOr(leg == null, leg == null ? 0 : leg.durationSeconds(),
                            leg == null ? "Pending" : formatDuration(leg.durationSeconds())),
                    revenueValue,
                    calculateStopProfit(stop, leg, stopRevenue)
            });
        }
    }

    private static final class CustomerTotals {
        private long costCents;
        private long revenueCents;
        private boolean hasCompleteCost = true;
        private boolean hasRevenue;
        private boolean hasEstimatedRevenue;

        /** Adds one stop to customer totals and tracks incomplete or estimated inputs. */
        void addStop(
                ManifestImporter.StopSummary stop,
                GoogleMapsRouter.LegEstimate leg,
                RevenueImporter.StopRevenue stopRevenue,
                LouisianaDieselPrice.Price dieselPrice) {
            if (leg == null || dieselPrice == null) {
                hasCompleteCost = false;
            } else {
                long totalSeconds = leg.durationSeconds() + stop.estimatedMinutes() * 60L;
                costCents += Math.round(calculateDriverCost(
                        leg.distanceMeters(), totalSeconds, dieselPrice.pricePerGallon()) * 100);
            }
            if (stopRevenue != null) {
                hasRevenue = true;
                revenueCents += stopRevenue.amount().multiply(BigDecimal.valueOf(100)).longValue();
                hasEstimatedRevenue |= stopRevenue.estimatedShipments() > 0;
            }
        }

        /** Returns aggregated customer revenue minus aggregated customer cost in cents. */
        long profitCents() {
            return revenueCents - costCents;
        }
    }

    private record CustomerShipment(
            ManifestImporter.StopSummary stop,
            GoogleMapsRouter.LegEstimate leg,
            RevenueImporter.StopRevenue revenue) {
    }

    /**
     * Calculates one stop's profit from its inbound leg, stop-service time, and matched revenue.
     * Estimated revenue remains visibly marked in the returned value.
     */
    private FinancialValue calculateStopProfit(
            ManifestImporter.StopSummary stop,
            GoogleMapsRouter.LegEstimate leg,
            RevenueImporter.StopRevenue stopRevenue) {
        if (leg == null || stopRevenue == null || currentDieselPrice == null) {
            return FinancialValue.pending(1);
        }
        long stopTotalSeconds = leg.durationSeconds() + stop.estimatedMinutes() * 60L;
        long costCents = Math.round(calculateDriverCost(
                leg.distanceMeters(), stopTotalSeconds, currentDieselPrice.pricePerGallon()) * 100);
        long revenueCents = stopRevenue.amount().multiply(BigDecimal.valueOf(100)).longValue();
        long profitCents = revenueCents - costCents;
        return FinancialValue.of(
                profitCents,
                formatMoney(profitCents / 100.0)
                        + (stopRevenue.estimatedShipments() > 0 ? " (est.)" : ""),
                stopRevenue.unmatchedShipments() > 0
                        ? FinancialStatus.WARNING
                        : profitCents >= 0 ? FinancialStatus.POSITIVE : FinancialStatus.NEGATIVE,
                profitCents >= 0 ? 1 : 0);
    }

    /** Formats an integer minute count for compact table display. */
    private static String formatMinutes(int minutes) {
        int hours = minutes / 60;
        int remainingMinutes = minutes % 60;
        if (hours == 0) {
            return remainingMinutes + " min";
        }
        return hours + " hr " + remainingMinutes + " min";
    }

    /** Formats a second count as whole minutes and hours. */
    private static String formatDuration(long seconds) {
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        if (hours == 0) {
            return minutes + " min";
        }
        return hours + " hr " + minutes + " min";
    }

    /** Converts meters to miles and formats the result to one decimal place. */
    private static String formatMiles(long meters) {
        return String.format(Locale.US, "%.1f mi", meters / 1609.344);
    }

    /** Returns unique HAWB / MAWB pairs as a comma-separated table value. */
    private static String formatShipmentReferences(List<ManifestImporter.ShipmentReference> shipments) {
        return shipments.stream()
                .distinct()
                .map(reference -> displayIdentifier(reference.hawb()) + " / "
                        + displayIdentifier(reference.mawb()))
                .reduce((first, second) -> first + ", " + second)
                .orElse("Missing");
    }

    /** Replaces blank or dash shipment identifiers with a display-safe dash. */
    private static String displayIdentifier(String identifier) {
        return identifier == null || identifier.isBlank() || "-".equals(identifier) ? "-" : identifier;
    }

    /**
     * Calculates fuel, $0.25/mile vehicle cost, and $25/hour labor for a route or stop.
     * Truck fuel efficiency is fixed at 8 miles per gallon.
     */
    static double calculateDriverCost(long distanceMeters, long totalSeconds, double dieselPricePerGallon) {
        double miles = distanceMeters / 1609.344;
        double hours = totalSeconds / 3600.0;
        double fuelCostPerMile = dieselPricePerGallon / TRUCK_MILES_PER_GALLON;
        return miles * (fuelCostPerMile + VEHICLE_COST_PER_MILE) + hours * DRIVER_COST_PER_HOUR;
    }

    /** Formats an amount as US currency with two decimal places. */
    private static String formatMoney(double amount) {
        return String.format(Locale.US, "$%.2f", amount);
    }

    private record ImportResult(List<ManifestImporter.RouteSummary> routes,
            List<GoogleMapsRouter.RouteEstimate> routeEstimates, LouisianaDieselPrice.Price dieselPrice,
            String routingError, String dieselError) {
    }

    private record RevenueSummary(int matched, int unmatched) {
    }

    private record CheckValue(boolean available, boolean passed, int evaluated, int failed)
            implements Comparable<CheckValue> {
        /** Creates a not-yet-evaluable profitability check. */
        static CheckValue pending() {
            return new CheckValue(false, false, 0, 0);
        }

        /** Creates a completed profitability check with evaluated/failing stop counts. */
        static CheckValue of(boolean passed, int evaluated, int failed) {
            return new CheckValue(true, passed, evaluated, failed);
        }

        @Override
        /** Sorts failed, pending, or passed route checks consistently. */
        public int compareTo(CheckValue other) {
            if (available != other.available) {
                return available ? 1 : -1;
            }
            if (passed != other.passed) {
                return passed ? 1 : -1;
            }
            return Integer.compare(failed, other.failed);
        }

        @Override
        /** Renders PASS, FAIL with counts, or Pending. */
        public String toString() {
            return available ? (passed ? "PASS" : "FAIL (" + failed + "/" + evaluated + ")") : "Pending";
        }
    }

    private enum FinancialStatus {
        POSITIVE,
        WARNING,
        NEGATIVE,
        PENDING
    }

    private record FinancialValue(long value, String display, FinancialStatus status, int sortPriority) {
        /** Creates a sortable financial cell with its display text and color status. */
        static FinancialValue of(long value, String display, FinancialStatus status, int sortPriority) {
            return new FinancialValue(value, display, status, sortPriority);
        }

        /** Creates a pending financial cell with an explicit sort priority. */
        static FinancialValue pending(int sortPriority) {
            return new FinancialValue(0, "Pending", FinancialStatus.PENDING, sortPriority);
        }

        @Override
        /** Returns the display text used by the JTable renderer. */
        public String toString() {
            return display;
        }
    }

    private record SortableNumber(boolean pending, long value, String display)
            implements Comparable<SortableNumber> {
        /** Creates a calculated numeric table value. */
        static SortableNumber of(long value, String display) {
            return new SortableNumber(false, value, display);
        }

        /** Creates a pending numeric table value. */
        static SortableNumber pendingValue() {
            return new SortableNumber(true, 0, "Pending");
        }

        /** Chooses a pending or calculated value from the same display model. */
        static SortableNumber pendingOr(boolean pending, long value, String display) {
            return pending ? pendingValue() : of(value, display);
        }

        @Override
        /** Sorts by numeric value and places pending values last. */
        public int compareTo(SortableNumber other) {
            if (pending != other.pending) {
                return pending ? 1 : -1;
            }
            return pending ? 0 : Long.compare(value, other.value);
        }

        @Override
        /** Returns the formatted numeric text. */
        public String toString() {
            return display;
        }
    }

    private final class FileDropHandler extends TransferHandler {
        @Override
        /** Accepts file-list drag operations while rejecting unsupported drop types. */
        public boolean canImport(TransferSupport support) {
            return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
        }

        @Override
        /**
         * Detects dropped manifest/revenue files, imports manifests first, and rejects duplicates.
         */
        public boolean importData(TransferSupport support) {
            if (!canImport(support)) {
                return false;
            }
            try {
                @SuppressWarnings("unchecked")
                List<File> files = (List<File>) support.getTransferable()
                        .getTransferData(DataFlavor.javaFileListFlavor);
                Path manifest = null;
                Path revenue = null;
                for (File file : files) {
                    switch (detectDroppedFile(file.toPath())) {
                        case MANIFEST -> manifest = requireSingle(manifest, file.toPath(), "manifest");
                        case REVENUE -> revenue = requireSingle(revenue, file.toPath(), "revenue");
                    }
                }
                if (manifest != null) {
                    loadManifest(manifest, revenue);
                } else if (revenue != null && !loadedRoutes.isEmpty()) {
                    loadRevenue(revenue);
                } else if (revenue != null) {
                    throw new IllegalArgumentException("Import a manifest before importing the revenue report.");
                } else {
                    throw new IllegalArgumentException(
                            "Drop one manifest CSV/XLSX and optionally one revenue CSV.");
                }
                return true;
            } catch (Exception exception) {
                JOptionPane.showMessageDialog(App.this, exception.getMessage(), "File drop failed",
                        JOptionPane.ERROR_MESSAGE);
            }
            return false;
        }

        /** Prevents a second file of the same role in one drop. */
        private static Path requireSingle(Path existing, Path next, String type) {
            if (existing != null) {
                throw new IllegalArgumentException("Only one " + type + " file can be imported at a time.");
            }
            return next;
        }

        /** Classifies a dropped file from its extension and CSV header fields. */
        private static DroppedFileType detectDroppedFile(Path path) throws IOException {
            String filename = path.getFileName().toString().toLowerCase(Locale.ROOT);
            if (filename.endsWith(".xlsx")) {
                return DroppedFileType.MANIFEST;
            }
            if (!filename.endsWith(".csv")) {
                throw new IllegalArgumentException("Unsupported file: " + path.getFileName());
            }
            String header;
            try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                header = reader.readLine();
            }
            String normalizedHeader = header == null ? "" : header
                    .replace("\ufeff", "")
                    .toLowerCase(Locale.ROOT);
            if (normalizedHeader.contains("route name")) {
                return DroppedFileType.MANIFEST;
            }
            if (normalizedHeader.contains("hawb") && normalizedHeader.contains("mawb")) {
                return DroppedFileType.REVENUE;
            }
            throw new IllegalArgumentException("Could not identify " + path.getFileName()
                    + " as a manifest or revenue CSV.");
        }
    }

    private enum DroppedFileType {
        MANIFEST,
        REVENUE
    }

    /** Launches the application on the Swing event-dispatch thread. */
    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // Use Swing's default look and feel when the system one is unavailable.
        }
        javax.swing.SwingUtilities.invokeLater(() -> new App().setVisible(true));
    }
}
