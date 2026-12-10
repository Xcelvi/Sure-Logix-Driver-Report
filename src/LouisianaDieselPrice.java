import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

final class LouisianaDieselPrice {
    private static final URI ENDPOINT = URI.create(
            "https://api.oilpriceapi.com/v1/prices/latest?by_code=DIESEL_RETAIL_STATE_LA_USD");

    private final String apiKey;
    private final HttpClient httpClient;

    LouisianaDieselPrice(String apiKey) {
        this(apiKey, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build());
    }

    LouisianaDieselPrice(String apiKey, HttpClient httpClient) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("OILPRICEAPI_KEY is not set.");
        }
        this.apiKey = apiKey;
        this.httpClient = httpClient;
    }

    static LouisianaDieselPrice fromEnvironment() {
        return new LouisianaDieselPrice(System.getenv("OILPRICEAPI_KEY"));
    }

    Price fetch() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(ENDPOINT)
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Token " + apiKey)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        JsonElement payload = JsonParser.parseString(response.body());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException(errorMessage(response.statusCode(), payload));
        }

        JsonObject priceObject = findObjectContainingPrice(payload);
        if (priceObject == null) {
            throw new IOException("OilPriceAPI returned a response without a diesel price.");
        }
        double price = priceObject.get("price").getAsDouble();
        String unit = stringValue(priceObject, "unit", "gallon");
        String code = stringValue(priceObject, "code", "DIESEL_RETAIL_STATE_LA_USD");
        String source = stringValue(priceObject, "source", "OilPriceAPI");
        String updatedAt = stringValue(priceObject, "created_at", "");
        return new Price(price, unit, code, source, updatedAt);
    }

    private static JsonObject findObjectContainingPrice(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                JsonObject match = findObjectContainingPrice(child);
                if (match != null) {
                    return match;
                }
            }
            return null;
        }
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            if (object.has("price") && object.get("price").isJsonPrimitive()) {
                return object;
            }
            for (String key : object.keySet()) {
                JsonObject match = findObjectContainingPrice(object.get(key));
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    private static String errorMessage(int statusCode, JsonElement payload) {
        if (payload != null && payload.isJsonObject()) {
            JsonObject object = payload.getAsJsonObject();
            for (String key : new String[] { "error", "message", "detail" }) {
                if (object.has(key) && object.get(key).isJsonPrimitive()) {
                    return "OilPriceAPI request failed (" + statusCode + "): "
                            + object.get(key).getAsString();
                }
            }
        }
        return "OilPriceAPI request failed with HTTP " + statusCode + ".";
    }

    private static String stringValue(JsonObject object, String key, String fallback) {
        return object.has(key) && !object.get(key).isJsonNull()
                ? object.get(key).getAsString()
                : fallback;
    }

    record Price(double pricePerGallon, String unit, String code, String source, String updatedAt) {
        @Override
        public String toString() {
            String updated = updatedAt.isEmpty() ? "" : " (updated " + updatedAt + ")";
            return String.format("Louisiana diesel: $%.4f/%s%s [%s]", pricePerGallon, unit, updated, source);
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println(fromEnvironment().fetch());
    }
}
