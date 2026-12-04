package com.example.inventory;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CloudinaryUploader {

    private static final String CLOUD_NAME = "fhwmkn6v";
    private static final String UPLOAD_PRESET = "smart_shelf_upload";
    private static final String UPLOAD_URL =
            "https://api.cloudinary.com/v1_1/" + CLOUD_NAME + "/image/upload";

    private static final ExecutorService EXECUTOR =
            Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER =
            new Handler(Looper.getMainLooper());

    private CloudinaryUploader() {
    }

    public interface UploadCallback {
        void onSuccess(String secureUrl);
        void onError(Exception error);
    }

    public static void upload(
            Context context,
            Uri imageUri,
            String folder,
            UploadCallback callback
    ) {
        Context appContext = context.getApplicationContext();

        EXECUTOR.execute(() -> {
            HttpURLConnection connection = null;

            try {
                if (imageUri == null) {
                    throw new IllegalArgumentException("Please select an image first.");
                }

                ContentResolver resolver = appContext.getContentResolver();
                String mimeType = resolver.getType(imageUri);

                if (mimeType == null || !mimeType.startsWith("image/")) {
                    throw new IllegalArgumentException("The selected file is not a supported image.");
                }

                String boundary = "----SmartShelf" + UUID.randomUUID();
                URL url = new URL(UPLOAD_URL);
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(60000);
                connection.setDoOutput(true);
                connection.setDoInput(true);
                connection.setRequestProperty(
                        "Content-Type", "multipart/form-data; boundary=" + boundary
                );

                try (OutputStream output = new BufferedOutputStream(
                        connection.getOutputStream())) {

                    writeTextPart(output, boundary, "upload_preset", UPLOAD_PRESET);

                    if (folder != null && !folder.trim().isEmpty()) {
                        writeTextPart(output, boundary, "folder", folder.trim());
                    }

                    String fileName = getFileName(resolver, imageUri);
                    output.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                    output.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" +
                            escapeFileName(fileName) + "\"\r\n").getBytes(StandardCharsets.UTF_8));
                    output.write(("Content-Type: " + mimeType + "\r\n\r\n")
                            .getBytes(StandardCharsets.UTF_8));

                    InputStream rawInput = resolver.openInputStream(imageUri);
                    if (rawInput == null) {
                        throw new IllegalStateException("Unable to read the selected image.");
                    }

                    try (InputStream input = new BufferedInputStream(rawInput)) {
                        byte[] buffer = new byte[8192];
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            output.write(buffer, 0, count);
                        }
                    }

                    output.write(("\r\n--" + boundary + "--\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    output.flush();
                }

                int responseCode = connection.getResponseCode();
                InputStream responseStream = responseCode >= 200 && responseCode < 300
                        ? connection.getInputStream()
                        : connection.getErrorStream();

                StringBuilder response = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(responseStream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        response.append(line);
                    }
                }

                JSONObject json = new JSONObject(response.toString());

                if (responseCode < 200 || responseCode >= 300) {
                    String message = json.optJSONObject("error") != null
                            ? json.optJSONObject("error").optString("message", "Upload failed.")
                            : "Cloudinary upload failed with HTTP " + responseCode;
                    throw new IllegalStateException(message);
                }

                String secureUrl = json.optString("secure_url", "");
                if (secureUrl.isEmpty()) {
                    throw new IllegalStateException("Cloudinary did not return an image URL.");
                }

                MAIN_HANDLER.post(() -> callback.onSuccess(secureUrl));

            } catch (Exception error) {
                MAIN_HANDLER.post(() -> callback.onError(error));
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        });
    }

    private static void writeTextPart(
            OutputStream output,
            String boundary,
            String name,
            String value
    ) throws Exception {
        String part = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n";
        output.write(part.getBytes(StandardCharsets.UTF_8));
    }

    private static String getFileName(ContentResolver resolver, Uri uri) {
        String name = null;
        try (Cursor cursor = resolver.query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    name = cursor.getString(index);
                }
            }
        } catch (Exception ignored) {
        }

        if (name == null || name.trim().isEmpty()) {
            name = "smart_shelf_image.jpg";
        }
        return name;
    }

    private static String escapeFileName(String name) {
        return name.replace("\\", "_").replace("\"", "_")
                .replace("\r", "_").replace("\n", "_");
    }
}
