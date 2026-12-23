import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;

/**
 * A tiny product service for the gateway to protect. It uses only the JDK and knows nothing
 * about tokens or limits: that is the gateway's job. It logs every request it receives.
 */
public class ProductServer {

    private static final Map<String, String> PRODUCTS = new TreeMap<>(Map.of(
            "1", "{\"id\":1,\"name\":\"Keyboard\",\"price\":49.99}",
            "2", "{\"id\":2,\"name\":\"Mouse\",\"price\":19.99}",
            "3", "{\"id\":3,\"name\":\"Monitor\",\"price\":199.99}"));

    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(8081), 0);
        server.createContext("/", ProductServer::handle);
        server.setExecutor(Executors.newFixedThreadPool(20));
        server.start();
        System.out.println("Product service started on port 8081");
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        System.out.println("RECEIVED " + exchange.getRequestMethod() + " " + path
                + " user=" + exchange.getRequestHeaders().getFirst("X-User-Name"));

        String product = PRODUCTS.get(path.replaceFirst("^/products/", ""));
        if (!exchange.getRequestMethod().equals("GET")) {
            reply(exchange, 405, "{\"error\":\"Only GET is supported\"}");
        } else if (path.equals("/products")) {
            reply(exchange, 200, "[" + String.join(",", PRODUCTS.values()) + "]");
        } else if (path.startsWith("/products/") && product != null) {
            reply(exchange, 200, product);
        } else {
            reply(exchange, 404, "{\"error\":\"No such product\"}");
        }
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
