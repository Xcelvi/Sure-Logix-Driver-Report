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
import java.sql.SQLException;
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
import javax.swing.JTextField;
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
            new Object[] { "Customer", "Cost", "Revenue", "Revenue / stop", "Estimated profit", "Profit / stop" }, 0) {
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
    private final DefaultTableModel historyCustomerTableModel = new DefaultTableModel(
            new Object[] { "Customer", "Cost", "Revenue", "Revenue / stop", "Estimated profit", "Profit / stop" }, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel historyShipmentTableModel = new DefaultTableModel(
            new Object[] { "Customer", "Address", "HAWB / MAWB", "Service type(s)", "Records", "Stop time",
                    "Drive distance", "Drive time", "Revenue", "Profit" }, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel driverHistoryTableModel = new DefaultTableModel(
            new Object[] { "Driver", "Routes", "Total time", "Stops", "Cost", "Revenue", "Revenue / stop",
                    "Estimated profit", "Profit / stop" }, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel driverRouteHistoryTableModel = new DefaultTableModel(
            new Object[] { "Route", "Date", "Revenue revision", "Miles", "Drive time", "Total time",
                    "Revenue", "Cost", "Profit", "Unmatched" }, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable routeTable = new JTable(tableModel);
    private final JTable stopsTable = new JTable(stopTableModel);
    private final JTable customerTable = new JTable(customerTableModel);
    private final JTable customerShipmentTable = new JTable(customerShipmentTableModel);
    private final JTable historyCustomerTable = new JTable(historyCustomerTableModel);
    private final JTable historyShipmentTable = new JTable(historyShipmentTableModel);
    private final JTable driverHistoryTable = new JTable(driverHistoryTableModel);
    private final JTable driverRouteHistoryTable = new JTable(driverRouteHistoryTableModel);
    private final JButton importRevenueButton = new JButton("Import revenue");
    private final JTextField originAddressField = new JTextField(24);
    private final JComboBox<String> financialSortMode = new JComboBox<>(
            new String[] { "Amount", "Status / Color" });
    private final JLabel statusLabel = new JLabel("Drop a manifest here or choose a file to begin.");
    private final JLabel totalsLabel = new JLabel("No manifest loaded");
    private List<ManifestImporter.RouteSummary> loadedRoutes = List.of();
    private List<GoogleMapsRouter.RouteEstimate> routeEstimates = List.of();
    private List<RevenueImporter.RouteRevenue> routeRevenues = List.of();
    private LouisianaDieselPrice.Price currentDieselPrice;
    private String currentManifestImportId;
    private Map<String, List<CustomerShipment>> customerShipmentsByName = new HashMap<>();
    private Map<String, List<RouteHistoryStore.HistoricalShipment>> historyShipmentsByCustomer = new HashMap<>();
    private Map<String, List<RouteHistoryStore.HistoricalRoute>> historyRoutesByDriver = new HashMap<>();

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
        originAddressField.setToolTipText("Starting address; every route returns here");
        actions.add(new JLabel("Start / return:"));
        actions.add(originAddressField);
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
        styleTable(historyCustomerTable);
        styleTable(historyShipmentTable);
        styleTable(driverHistoryTable);
        styleTable(driverRouteHistoryTable);
        configureSorters();
        configureFinancialCellColors();
        customerTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && customerTable.getSelectedRow() >= 0) {
                int modelRow = customerTable.convertRowIndexToModel(customerTable.getSelectedRow());
                showCustomerShipments((String) customerTableModel.getValueAt(modelRow, 0));
            }
        });
        historyCustomerTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && historyCustomerTable.getSelectedRow() >= 0) {
                int modelRow = historyCustomerTable.convertRowIndexToModel(historyCustomerTable.getSelectedRow());
                showHistoryShipments((String) historyCustomerTableModel.getValueAt(modelRow, 0));
            }
        });
        driverHistoryTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && driverHistoryTable.getSelectedRow() >= 0) {
                int modelRow = driverHistoryTable.convertRowIndexToModel(driverHistoryTable.getSelectedRow());
                showDriverHistoryRoutes((String) driverHistoryTableModel.getValueAt(modelRow, 0));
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
        JScrollPane historyCustomerScroll = new JScrollPane(historyCustomerTable);
        historyCustomerScroll.setBorder(BorderFactory.createTitledBorder("Historical customer profitability"));
        JScrollPane historyShipmentScroll = new JScrollPane(historyShipmentTable);
        historyShipmentScroll.setBorder(BorderFactory.createTitledBorder("Historical shipments for customer"));
        JSplitPane historyTables = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                historyCustomerScroll, historyShipmentScroll);
        historyTables.setResizeWeight(0.45);
        historyTables.setContinuousLayout(true);
        JTabbedPane reports = new JTabbedPane();
        reports.addTab("Routes", tables);
        reports.addTab("Customers", customerTables);
        reports.addTab("Customer History", historyTables);
        JScrollPane driverHistoryScroll = new JScrollPane(driverHistoryTable);
        driverHistoryScroll.setBorder(BorderFactory.createTitledBorder("Historical driver profitability"));
        JScrollPane driverRouteHistoryScroll = new JScrollPane(driverRouteHistoryTable);
        driverRouteHistoryScroll.setBorder(BorderFactory.createTitledBorder("Routes for selected driver"));
        JSplitPane driverHistoryTables = new JSplitPane(
                JSplitPane.VERTICAL_SPLIT, driverHistoryScroll, driverRouteHistoryScroll);
        driverHistoryTables.setResizeWeight(0.42);
        driverHistoryTables.setContinuousLayout(true);
        reports.addTab("Driver History", driverHistoryTables);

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
        loadHistoryReport();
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
        final String requestedOrigin = originAddressField.getText().trim();
        statusLabel.setText("Reading " + path.getFileName() + " and calculating routes...");
        new SwingWorker<ImportResult, Void>() {
            /** Performs file parsing and both external API calls away from the Swing UI thread. */
            @Override
            protected ImportResult doInBackground() throws Exception {
                List<ManifestImporter.RouteSummary> routes = ManifestImporter.read(path);
                GoogleMapsRouter router = GoogleMapsRouter.fromEnvironment(requestedOrigin);
                String validatedOrigin = router.validateOrigin();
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
                String manifestImportId = null;
                String persistenceError = null;
                try {
                    manifestImportId = RouteHistoryStore.forUserData()
                            .saveManifest(path, routes, estimates, dieselPrice, validatedOrigin);
                } catch (SQLException exception) {
                    persistenceError = exception.getMessage();
                }
                return new ImportResult(routes, estimates, dieselPrice, manifestImportId,
                        routingError, dieselError, persistenceError);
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
                    currentManifestImportId = result.manifestImportId();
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
                    if (result.persistenceError() != null) {
                        statusLabel.setText(statusLabel.getText() + "; history unavailable: "
                                + result.persistenceError());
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
                    loadHistoryReport();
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
        String manifestImportIdSnapshot = currentManifestImportId;
        new SwingWorker<RevenueLoadResult, Void>() {
            /** Allocates revenue for the saved route snapshot off the Swing UI thread. */
            @Override
            protected RevenueLoadResult doInBackground() throws Exception {
                List<RevenueImporter.RouteRevenue> revenues = RevenueImporter.allocate(path, routesSnapshot);
                String revenueImportId = null;
                String persistenceError = null;
                if (manifestImportIdSnapshot != null) {
                    try {
                        revenueImportId = RouteHistoryStore.forUserData()
                                .saveRevenue(path, manifestImportIdSnapshot, revenues);
                    } catch (SQLException exception) {
                        persistenceError = exception.getMessage();
                    }
                } else {
                    persistenceError = "The manifest was not saved to history.";
                }
                return new RevenueLoadResult(revenues, revenueImportId, persistenceError);
            }

            /** Applies revenue/profit results and reports match warnings or import errors. */
            @Override
            protected void done() {
                try {
                    RevenueLoadResult result = get();
                    routeRevenues = result.routeRevenues();
                    applyRouteRevenue();
                    updateCustomerReport();
                    loadHistoryReport();
                    if (routeTable.getSelectedRow() >= 0) {
                        showStops(routeTable.convertRowIndexToModel(routeTable.getSelectedRow()));
                    }
                    RevenueSummary summary = summarizeRevenue(routeRevenues);
                    statusLabel.setText(path.getFileName() + " loaded  |  "
                            + summary.matched() + " shipments matched  |  "
                            + summary.unmatched() + " unmatched");
                    if (result.persistenceError() != null) {
                        statusLabel.setText(statusLabel.getText() + "; history unavailable: "
                                + result.persistenceError());
                    }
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
                    "Origin", "Return to " + estimate.originAddress(), "", "Origin return",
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
        customerSorter.setComparator(4,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        customerSorter.setComparator(5,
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

        TableRowSorter<DefaultTableModel> historyCustomerSorter = new TableRowSorter<>(historyCustomerTableModel);
        historyCustomerSorter.setComparator(1, numericComparator);
        historyCustomerSorter.setComparator(2,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        historyCustomerSorter.setComparator(3,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        historyCustomerSorter.setComparator(4,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        historyCustomerSorter.setComparator(5,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        historyCustomerTable.setRowSorter(historyCustomerSorter);

        TableRowSorter<DefaultTableModel> historyShipmentSorter = new TableRowSorter<>(historyShipmentTableModel);
        for (int column : new int[] { 4, 5, 6, 7 }) {
            historyShipmentSorter.setComparator(column, numericComparator);
        }
        historyShipmentSorter.setComparator(8,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        historyShipmentSorter.setComparator(9,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        historyShipmentTable.setRowSorter(historyShipmentSorter);

        TableRowSorter<DefaultTableModel> driverHistorySorter = new TableRowSorter<>(driverHistoryTableModel);
        driverHistorySorter.setComparator(1, numericComparator);
        driverHistorySorter.setComparator(2, numericComparator);
        driverHistorySorter.setComparator(3, numericComparator);
        driverHistorySorter.setComparator(4, numericComparator);
        driverHistorySorter.setComparator(5,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        driverHistorySorter.setComparator(6,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        driverHistorySorter.setComparator(7,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        driverHistorySorter.setComparator(8,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        driverHistoryTable.setRowSorter(driverHistorySorter);

        TableRowSorter<DefaultTableModel> driverRouteSorter =
                new TableRowSorter<>(driverRouteHistoryTableModel);
        driverRouteSorter.setComparator(2, numericComparator);
        driverRouteSorter.setComparator(3, numericComparator);
        driverRouteSorter.setComparator(4, numericComparator);
        driverRouteSorter.setComparator(5, numericComparator);
        driverRouteSorter.setComparator(6,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        driverRouteSorter.setComparator(7, numericComparator);
        driverRouteSorter.setComparator(8,
                (left, right) -> compareFinancial((FinancialValue) left, (FinancialValue) right));
        driverRouteSorter.setComparator(9, numericComparator);
        driverRouteHistoryTable.setRowSorter(driverRouteSorter);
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
        if (historyCustomerTable.getRowSorter() instanceof TableRowSorter<?> historySorter) {
            ((TableRowSorter<DefaultTableModel>) historySorter).allRowsChanged();
        }
        if (historyShipmentTable.getRowSorter() instanceof TableRowSorter<?> historyShipmentSorter) {
            ((TableRowSorter<DefaultTableModel>) historyShipmentSorter).allRowsChanged();
        }
        if (driverHistoryTable.getRowSorter() instanceof TableRowSorter<?> sorter) {
            ((TableRowSorter<DefaultTableModel>) sorter).allRowsChanged();
        }
        if (driverRouteHistoryTable.getRowSorter() instanceof TableRowSorter<?> sorter) {
            ((TableRowSorter<DefaultTableModel>) sorter).allRowsChanged();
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
        customerTable.getColumnModel().getColumn(4).setCellRenderer(renderer);
        customerTable.getColumnModel().getColumn(5).setCellRenderer(renderer);
        customerShipmentTable.getColumnModel().getColumn(8).setCellRenderer(renderer);
        customerShipmentTable.getColumnModel().getColumn(9).setCellRenderer(renderer);
        historyCustomerTable.getColumnModel().getColumn(2).setCellRenderer(renderer);
        historyCustomerTable.getColumnModel().getColumn(3).setCellRenderer(renderer);
        historyCustomerTable.getColumnModel().getColumn(4).setCellRenderer(renderer);
        historyCustomerTable.getColumnModel().getColumn(5).setCellRenderer(renderer);
        historyShipmentTable.getColumnModel().getColumn(8).setCellRenderer(renderer);
        historyShipmentTable.getColumnModel().getColumn(9).setCellRenderer(renderer);
        driverHistoryTable.getColumnModel().getColumn(5).setCellRenderer(renderer);
        driverHistoryTable.getColumnModel().getColumn(6).setCellRenderer(renderer);
        driverHistoryTable.getColumnModel().getColumn(7).setCellRenderer(renderer);
        driverHistoryTable.getColumnModel().getColumn(8).setCellRenderer(renderer);
        driverRouteHistoryTable.getColumnModel().getColumn(6).setCellRenderer(renderer);
        driverRouteHistoryTable.getColumnModel().getColumn(8).setCellRenderer(renderer);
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
        for (int routeIndex = 0; routeIndex < loadedRoutes.size(); routeIndex++) {
            GoogleMapsRouter.RouteEstimate estimate = routeIndex < routeEstimates.size()
                    ? routeEstimates.get(routeIndex)
                    : null;
            List<ManifestImporter.StopSummary> routeStops = estimate == null
                    ? loadedRoutes.get(routeIndex).stops()
                    : estimate.stops();
            RevenueImporter.RouteRevenue routeRevenue = routeIndex < routeRevenues.size()
                    ? routeRevenues.get(routeIndex)
                    : null;
            for (int stopIndex = 0; stopIndex < routeStops.size(); stopIndex++) {
                ManifestImporter.StopSummary stop = routeStops.get(stopIndex);
                GoogleMapsRouter.LegEstimate leg = estimate != null && stopIndex < estimate.legs().size()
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
                totals.hasRevenue
                        ? FinancialValue.of(
                                totals.stopCount == 0 ? 0 : Math.round(
                                        (double) totals.revenueCents / totals.stopCount),
                                totals.stopCount == 0 ? "Pending"
                                        : formatMoney(totals.revenueCents / 100.0 / totals.stopCount)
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
                        : FinancialValue.pending(1),
                totals.hasRevenue && totals.hasCompleteCost
                        ? FinancialValue.of(
                                totals.stopCount == 0 ? 0 : Math.round(
                                        (double) totals.profitCents() / totals.stopCount),
                                totals.stopCount == 0 ? "Pending"
                                        : formatMoney(totals.profitCents() / 100.0 / totals.stopCount)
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

    /** Loads persisted latest-revision rows into the historical customer summary and detail hash map. */
    private void loadHistoryReport() {
        new SwingWorker<List<RouteHistoryStore.HistoricalShipment>, Void>() {
            @Override
            protected List<RouteHistoryStore.HistoricalShipment> doInBackground() throws Exception {
                List<RouteHistoryStore.HistoricalShipment> shipments =
                        RouteHistoryStore.forUserData().loadHistoricalShipments();
                loadDriverHistoryReport();
                return shipments;
            }

            @Override
            protected void done() {
                try {
                    populateHistoryReport(get());
                } catch (Exception exception) {
                    Throwable cause = exception.getCause() == null ? exception : exception.getCause();
                    historyCustomerTableModel.setRowCount(0);
                    historyShipmentTableModel.setRowCount(0);
                    statusLabel.setText("History unavailable: " + cause.getMessage());
                }
            }
        }.execute();
    }

    /** Loads persisted route rows and builds the historical driver summary/details. */
    private void loadDriverHistoryReport() {
        try {
            List<RouteHistoryStore.HistoricalRoute> routes =
                    RouteHistoryStore.forUserData().loadHistoricalRoutes();
            javax.swing.SwingUtilities.invokeLater(() -> populateDriverHistoryReport(routes));
        } catch (SQLException exception) {
            javax.swing.SwingUtilities.invokeLater(() -> {
                driverHistoryTableModel.setRowCount(0);
                driverRouteHistoryTableModel.setRowCount(0);
                statusLabel.setText("Driver history unavailable: " + exception.getMessage());
            });
        }
    }

    /** Aggregates historical routes by driver and stores route details in a hash map. */
    private void populateDriverHistoryReport(List<RouteHistoryStore.HistoricalRoute> routes) {
        driverHistoryTableModel.setRowCount(0);
        driverRouteHistoryTableModel.setRowCount(0);
        historyRoutesByDriver = new HashMap<>();
        Map<String, HistoricalDriverTotals> totals = new LinkedHashMap<>();
        for (RouteHistoryStore.HistoricalRoute route : routes) {
            String driver = route.driverName() == null || route.driverName().isBlank()
                    ? "Unspecified"
                    : route.driverName();
            historyRoutesByDriver.computeIfAbsent(driver, ignored -> new ArrayList<>()).add(route);
            totals.computeIfAbsent(driver, ignored -> new HistoricalDriverTotals()).add(route);
        }
        totals.forEach((driver, driverTotals) ->
                driverHistoryTableModel.addRow(new Object[] {
                        driver,
                        SortableNumber.of(driverTotals.routeCount, Integer.toString(driverTotals.routeCount)),
                        SortableNumber.of(driverTotals.totalSeconds,
                                formatDuration(driverTotals.totalSeconds)),
                        SortableNumber.of(driverTotals.stopCount, Integer.toString(driverTotals.stopCount)),
                        SortableNumber.pendingOr(!driverTotals.costComplete, driverTotals.costCents,
                                driverTotals.costComplete
                                        ? formatMoney(driverTotals.costCents / 100.0)
                                        : "Pending"),
                        FinancialValue.of(
                                driverTotals.revenueCents,
                                formatMoney(driverTotals.revenueCents / 100.0)
                                        + (driverTotals.estimated ? " (est.)" : ""),
                                driverTotals.estimated ? FinancialStatus.WARNING : FinancialStatus.POSITIVE,
                                driverTotals.estimated ? 0 : 1),
                        FinancialValue.of(
                                driverTotals.stopCount == 0 ? 0 : Math.round(
                                        (double) driverTotals.revenueCents / driverTotals.stopCount),
                                driverTotals.stopCount == 0 ? "Pending"
                                        : formatMoney(driverTotals.revenueCents / 100.0
                                                / driverTotals.stopCount)
                                                + (driverTotals.estimated ? " (est.)" : ""),
                                driverTotals.estimated ? FinancialStatus.WARNING : FinancialStatus.POSITIVE,
                                driverTotals.estimated ? 0 : 1),
                        driverTotals.costComplete
                                ? FinancialValue.of(
                                        driverTotals.profitCents(),
                                        formatMoney(driverTotals.profitCents() / 100.0)
                                                + (driverTotals.estimated ? " (est.)" : ""),
                                        driverTotals.estimated
                                                ? FinancialStatus.WARNING
                                                : driverTotals.profitCents() >= 0
                                                        ? FinancialStatus.POSITIVE
                                                        : FinancialStatus.NEGATIVE,
                                        driverTotals.profitCents() >= 0 ? 1 : 0)
                                : FinancialValue.pending(1),
                        driverTotals.costComplete
                                ? FinancialValue.of(
                                        driverTotals.stopCount == 0 ? 0 : Math.round(
                                                (double) driverTotals.profitCents() / driverTotals.stopCount),
                                        driverTotals.stopCount == 0 ? "Pending"
                                                : formatMoney(driverTotals.profitCents() / 100.0
                                                        / driverTotals.stopCount)
                                                        + (driverTotals.estimated ? " (est.)" : ""),
                                        driverTotals.estimated
                                                ? FinancialStatus.WARNING
                                                : driverTotals.profitCents() >= 0
                                                        ? FinancialStatus.POSITIVE
                                                        : FinancialStatus.NEGATIVE,
                                        driverTotals.profitCents() >= 0 ? 1 : 0)
                                : FinancialValue.pending(1)
                }));
        if (driverHistoryTableModel.getRowCount() > 0) {
            driverHistoryTable.setRowSelectionInterval(0, 0);
        }
    }

    /** Populates the lower route table for the selected historical driver. */
    private void showDriverHistoryRoutes(String driver) {
        driverRouteHistoryTableModel.setRowCount(0);
        for (RouteHistoryStore.HistoricalRoute route
                : historyRoutesByDriver.getOrDefault(driver, List.of())) {
            boolean estimated = route.estimatedShipments() > 0;
            driverRouteHistoryTableModel.addRow(new Object[] {
                    route.routeName(),
                    route.manifestDate(),
                    SortableNumber.of(route.revenueRevision(), Integer.toString(route.revenueRevision())),
                    SortableNumber.of(route.distanceMeters(), formatMiles(route.distanceMeters())),
                    SortableNumber.of(route.driveSeconds(), formatDuration(route.driveSeconds())),
                    SortableNumber.of(route.totalSeconds(), formatDuration(route.totalSeconds())),
                    FinancialValue.of(
                            route.revenueCents(),
                            formatMoney(route.revenueCents() / 100.0) + (estimated ? " (est.)" : ""),
                            estimated ? FinancialStatus.WARNING : FinancialStatus.POSITIVE,
                            estimated ? 0 : 1),
                    SortableNumber.pendingOr(route.costCents() == null,
                            route.costCents() == null ? 0 : route.costCents(),
                            route.costCents() == null ? "Pending" : formatMoney(route.costCents() / 100.0)),
                    route.profitCents() == null
                            ? FinancialValue.pending(1)
                            : FinancialValue.of(
                                    route.profitCents(),
                                    formatMoney(route.profitCents() / 100.0) + (estimated ? " (est.)" : ""),
                                    estimated
                                            ? FinancialStatus.WARNING
                                            : route.profitCents() >= 0
                                                    ? FinancialStatus.POSITIVE
                                                    : FinancialStatus.NEGATIVE,
                                    route.profitCents() >= 0 ? 1 : 0),
                    SortableNumber.of(route.unmatchedShipments(),
                            Integer.toString(route.unmatchedShipments()))
            });
        }
    }

    /** Aggregates persisted rows by customer and selects the first customer after refresh. */
    private void populateHistoryReport(List<RouteHistoryStore.HistoricalShipment> shipments) {
        historyCustomerTableModel.setRowCount(0);
        historyShipmentTableModel.setRowCount(0);
        historyShipmentsByCustomer = new HashMap<>();
        Map<String, HistoricalCustomerTotals> totals = new LinkedHashMap<>();
        for (RouteHistoryStore.HistoricalShipment shipment : shipments) {
            String customer = shipment.customer() == null || shipment.customer().isBlank()
                    ? "Unspecified"
                    : shipment.customer();
            historyShipmentsByCustomer.computeIfAbsent(customer, ignored -> new ArrayList<>()).add(shipment);
            totals.computeIfAbsent(customer, ignored -> new HistoricalCustomerTotals()).add(shipment);
        }
        totals.forEach((customer, customerTotals) -> historyCustomerTableModel.addRow(new Object[] {
                customer,
                SortableNumber.pendingOr(!customerTotals.costComplete, customerTotals.costCents,
                        customerTotals.costComplete ? formatMoney(customerTotals.costCents / 100.0) : "Pending"),
                FinancialValue.of(
                        customerTotals.revenueCents,
                        formatMoney(customerTotals.revenueCents / 100.0)
                                + (customerTotals.estimated ? " (est.)" : ""),
                        customerTotals.estimated ? FinancialStatus.WARNING : FinancialStatus.POSITIVE,
                        customerTotals.estimated ? 0 : 1),
                FinancialValue.of(
                        customerTotals.stopCount == 0 ? 0 : Math.round(
                                (double) customerTotals.revenueCents / customerTotals.stopCount),
                        customerTotals.stopCount == 0 ? "Pending"
                                : formatMoney(customerTotals.revenueCents / 100.0 / customerTotals.stopCount)
                                        + (customerTotals.estimated ? " (est.)" : ""),
                        customerTotals.estimated ? FinancialStatus.WARNING : FinancialStatus.POSITIVE,
                        customerTotals.estimated ? 0 : 1),
                customerTotals.costComplete
                        ? FinancialValue.of(
                                customerTotals.profitCents(),
                                formatMoney(customerTotals.profitCents() / 100.0)
                                        + (customerTotals.estimated ? " (est.)" : ""),
                                customerTotals.estimated
                                        ? FinancialStatus.WARNING
                                        : customerTotals.profitCents() >= 0
                                                ? FinancialStatus.POSITIVE
                                                : FinancialStatus.NEGATIVE,
                                customerTotals.profitCents() >= 0 ? 1 : 0)
                        : FinancialValue.pending(1),
                customerTotals.costComplete
                        ? FinancialValue.of(
                                customerTotals.stopCount == 0 ? 0 : Math.round(
                                        (double) customerTotals.profitCents() / customerTotals.stopCount),
                                customerTotals.stopCount == 0 ? "Pending"
                                        : formatMoney(customerTotals.profitCents() / 100.0
                                                / customerTotals.stopCount)
                                                + (customerTotals.estimated ? " (est.)" : ""),
                                customerTotals.estimated
                                        ? FinancialStatus.WARNING
                                        : customerTotals.profitCents() >= 0
                                                ? FinancialStatus.POSITIVE
                                                : FinancialStatus.NEGATIVE,
                                customerTotals.profitCents() >= 0 ? 1 : 0)
                        : FinancialValue.pending(1)
        }));
        if (historyCustomerTableModel.getRowCount() > 0) {
            historyCustomerTable.setRowSelectionInterval(0, 0);
        }
    }

    /** Populates historical shipment rows for the selected customer from the indexed hash map. */
    private void showHistoryShipments(String customer) {
        historyShipmentTableModel.setRowCount(0);
        for (RouteHistoryStore.HistoricalShipment shipment
                : historyShipmentsByCustomer.getOrDefault(customer, List.of())) {
            boolean estimated = shipment.estimatedShipments() > 0;
            FinancialValue revenue = FinancialValue.of(
                    shipment.revenueCents(),
                    formatMoney(shipment.revenueCents() / 100.0) + (estimated ? " (est.)" : ""),
                    estimated ? FinancialStatus.WARNING : FinancialStatus.POSITIVE,
                    estimated ? 0 : 1);
            FinancialValue profit = shipment.costCents() == null
                    ? FinancialValue.pending(1)
                    : FinancialValue.of(
                            shipment.revenueCents() - shipment.costCents(),
                            formatMoney((shipment.revenueCents() - shipment.costCents()) / 100.0)
                                    + (estimated ? " (est.)" : ""),
                            estimated
                                    ? FinancialStatus.WARNING
                                    : shipment.revenueCents() >= shipment.costCents()
                                            ? FinancialStatus.POSITIVE
                                            : FinancialStatus.NEGATIVE,
                            shipment.revenueCents() >= shipment.costCents() ? 1 : 0);
            historyShipmentTableModel.addRow(new Object[] {
                    customer,
                    shipment.address(),
                    shipment.shipmentReferences(),
                    shipment.serviceTypes(),
                    SortableNumber.of(shipment.shipmentCount(), Integer.toString(shipment.shipmentCount())),
                    SortableNumber.of(shipment.estimatedStopMinutes(),
                            formatMinutes(shipment.estimatedStopMinutes())),
                    SortableNumber.of(shipment.distanceMeters(), formatMiles(shipment.distanceMeters())),
                    SortableNumber.of(shipment.durationSeconds(), formatDuration(shipment.durationSeconds())),
                    revenue,
                    profit
            });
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
        private int stopCount;
        private boolean hasCompleteCost = true;
        private boolean hasRevenue;
        private boolean hasEstimatedRevenue;

        /** Adds one stop to customer totals and tracks incomplete or estimated inputs. */
        void addStop(
                ManifestImporter.StopSummary stop,
                GoogleMapsRouter.LegEstimate leg,
                RevenueImporter.StopRevenue stopRevenue,
                LouisianaDieselPrice.Price dieselPrice) {
            stopCount++;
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

    private static final class HistoricalCustomerTotals {
        private long costCents;
        private long revenueCents;
        private int stopCount;
        private boolean costComplete = true;
        private boolean estimated;

        /** Adds one persisted routed stop to the historical customer aggregate. */
        void add(RouteHistoryStore.HistoricalShipment shipment) {
            stopCount++;
            if (shipment.costCents() == null) {
                costComplete = false;
            } else {
                costCents += shipment.costCents();
            }
            revenueCents += shipment.revenueCents();
            estimated |= shipment.estimatedShipments() > 0;
        }

        /** Returns aggregated historical revenue minus available cost. */
        long profitCents() {
            return revenueCents - costCents;
        }
    }

    private static final class HistoricalDriverTotals {
        private int routeCount;
        private int stopCount;
        private long totalSeconds;
        private long costCents;
        private long revenueCents;
        private boolean costComplete = true;
        private boolean estimated;

        /** Adds one persisted route to the historical driver aggregate. */
        void add(RouteHistoryStore.HistoricalRoute route) {
            routeCount++;
            stopCount += route.stopCount();
            totalSeconds += route.totalSeconds();
            if (route.costCents() == null) {
                costComplete = false;
            } else {
                costCents += route.costCents();
            }
            revenueCents += route.revenueCents();
            estimated |= route.estimatedShipments() > 0;
        }

        /** Returns aggregated historical revenue minus available route cost. */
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
        return CostModel.calculate(distanceMeters, totalSeconds, dieselPricePerGallon);
    }

    /** Formats an amount as US currency with two decimal places. */
    private static String formatMoney(double amount) {
        return String.format(Locale.US, "$%.2f", amount);
    }

    private record ImportResult(List<ManifestImporter.RouteSummary> routes,
            List<GoogleMapsRouter.RouteEstimate> routeEstimates, LouisianaDieselPrice.Price dieselPrice,
            String manifestImportId, String routingError, String dieselError, String persistenceError) {
    }

    private record RevenueLoadResult(List<RevenueImporter.RouteRevenue> routeRevenues,
            String revenueImportId, String persistenceError) {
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
