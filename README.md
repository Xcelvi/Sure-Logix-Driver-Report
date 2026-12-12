## Getting Started

This Maven project requires Java 25 LTS and Maven 3.9 or newer.

Build and test the application:

```shell
mvn clean test
```

Run the application:

```shell
mvn compile exec:java
```

## Google Maps Routing

Set a server-side API key with the Google Routes API enabled:

```shell
export GOOGLE_MAPS_API_KEY="your-key"
mvn compile exec:java
```

The application calculates real driving distance and traffic-aware drive time for every route. It starts
at the address entered in the **Start / return** field, follows each manifest stop in listed order, and
calculates the final return to that address. Google Maps must successfully validate the address before
the manifest is processed. Duplicate destinations resolved by Google Maps to the same place are counted
as one stop. The API key is read from the environment and is not stored in the project.

## Louisiana Diesel Price

Supply your OilPriceAPI key through the environment and run the standalone price client:

```shell
OILPRICEAPI_KEY="your-key" mvn compile exec:java -Dexec.mainClass=LouisianaDieselPrice
```

This calls OilPriceAPI for the latest Louisiana retail diesel average
(`DIESEL_RETAIL_STATE_LA_USD`) and prints the price per gallon. The key is not stored in the project.

When importing a manifest, the application makes one OilPriceAPI request and reuses that Louisiana
diesel price for every route in the sheet. Fuel cost per mile is calculated from the trucks'
8-miles-per-gallon rate, while driver labor remains $25 per total route hour.

## Revenue Reports

After importing the manifest, click **Import revenue** and select the order report CSV. Revenue is
matched by HAWB and MAWB, with HAWB-only fallback when the manifest MAWB is blank. Matching
HAWB/MAWB entries are counted once per route so pickup and delivery records at the same stop do not
duplicate revenue. Ambiguous matches and keys appearing across multiple routes produce warnings
that identify the affected route names.

## Local History

Every manifest import is stored in a local SQLite database with:

- Original route, stop, customer, service, HAWB, and MAWB data
- Google-resolved stops linked back to source manifest stops
- Google Maps leg distance and duration
- Diesel price and rate snapshot
- Route cost calculation
- Every revenue-report revision and its stop allocations
- Route revenue and profit for each revision

The database defaults to:

```shell
../data/history.sqlite3
```

From the `main` project folder, this resolves to the `data` folder beside `main` in the Sure Logix
project folder. Set `SURE_LOGIX_DATA_DIR` to choose another local folder. Imported CSV/XLSX contents are not committed
to Git, and API keys are never written to the database. New revenue reports are appended as revisions
instead of replacing prior values; each historical revision remains queryable.

Reimporting the exact same manifest file reuses its original history record and does not duplicate
routes, stops, or shipments. Revenue reports are appended as new revisions when their contents
change; importing the exact same revenue file reuses that revision.

The `latest_route_profitability` view exposes the most recent revenue revision for each route, while
the underlying tables retain earlier revisions for audits and later finalization.

## Folder Structure

- `src`: production Java sources
- `test`: JUnit test sources
- `target`: Maven build output

## Dependency Management

Dependencies are declared in `pom.xml`.
