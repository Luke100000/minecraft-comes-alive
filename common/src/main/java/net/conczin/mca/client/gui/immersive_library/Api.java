package net.conczin.mca.client.gui.immersive_library;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.conczin.mca.Config;
import net.conczin.mca.MCA;
import net.conczin.mca.client.gui.immersive_library.responses.ErrorResponse;
import net.conczin.mca.client.gui.immersive_library.responses.Response;
import net.minecraft.SharedConstants;
import org.apache.commons.io.IOUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

public class Api {
    private static final Gson gson = new Gson();
    private static final int TIMEOUT_MS = 10_000;

    public static Response request(HttpMethod httpMethod, Class<? extends Response> expectedAnswer, String url) {
        return request(httpMethod, expectedAnswer, url, null, null);
    }

    public static Response request(HttpMethod httpMethod, Class<? extends Response> expectedAnswer, String url, Map<String, String> queryParams) {
        return request(httpMethod, expectedAnswer, url, queryParams, null);
    }

    public static Response request(HttpMethod httpMethod, Class<? extends Response> expectedAnswer, String url, Map<String, String> queryParams, Map<String, ?> body) {
        return requestWithToken(httpMethod, expectedAnswer, url, queryParams, body, Auth.getToken());
    }

    public static Response requestWithToken(HttpMethod httpMethod, Class<? extends Response> expectedAnswer, String url,
                                            Map<String, String> queryParams, Map<String, ?> body, String token) {
        HttpURLConnection con = null;
        try {
            String fullUrl = Config.getInstance().immersiveLibraryUrl + "/" + url;

            // Append query params
            if (queryParams != null) {
                fullUrl = queryParams.keySet().stream()
                        .map(key -> key + "=" + URLEncoder.encode(queryParams.get(key), StandardCharsets.UTF_8))
                        .collect(Collectors.joining("&", fullUrl + "?", ""));
            }

            con = (HttpURLConnection) (URI.create(fullUrl)).toURL().openConnection();
            con.setConnectTimeout(TIMEOUT_MS);
            con.setReadTimeout(TIMEOUT_MS);

            // Set request method
            con.setRequestMethod(httpMethod.name());

            // Set request headers
            con.setRequestProperty("Content-Type", "application/json");
            con.setRequestProperty("Accept-Encoding", "gzip");
            con.setRequestProperty("Accept", "application/json");
            con.setRequestProperty("User-Agent", userAgent());

            // Authenticate
            if (token != null) {
                con.setRequestProperty("Authorization", "Bearer " + token);
            }

            // Set request body
            if (body != null && !body.isEmpty()) {
                con.setDoOutput(true);
                String jsonBody = gson.toJson(body);
                try (OutputStream output = con.getOutputStream()) {
                    output.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
            }

            // Send the request and read response
            int responseCode = con.getResponseCode();
            if (responseCode >= 400) {
                String error;
                try (InputStream errorStream = con.getErrorStream()) {
                    error = errorStream == null ? "" : IOUtils.toString(errorStream, StandardCharsets.UTF_8);
                }
                return new ErrorResponse(responseCode, errorMessage(error));
            }

            // Parse answer
            String response;
            try (InputStream stream = "gzip".equals(con.getContentEncoding())
                    ? new GZIPInputStream(con.getInputStream()) : con.getInputStream()) {
                response = IOUtils.toString(stream, StandardCharsets.UTF_8);
            }

            return gson.fromJson(response, expectedAnswer);
        } catch (IOException e) {
            MCA.LOGGER.warn(e);
            return new ErrorResponse(-1, e.toString());
        } catch (Exception e) {
            MCA.LOGGER.error(e);
            return new ErrorResponse(-1, e.toString());
        } finally {
            if (con != null) {
                con.disconnect();
            }
        }
    }

    private static String errorMessage(String error) {
        try {
            JsonObject object = gson.fromJson(error, JsonObject.class);
            if (object != null && object.has("message")) {
                return object.get("message").getAsString();
            }
        } catch (RuntimeException ignored) {
            // Fall back to the raw body
        }
        return error;
    }

    private static String userAgent() {
        return "MCA/%s Minecraft/%s Java/%s".formatted(
                MCA.platformHelper.getModVersion(),
                SharedConstants.getCurrentVersion().getName(),
                System.getProperty("java.version"));
    }

    public enum HttpMethod {
        POST, GET, DELETE, PUT
    }
}
