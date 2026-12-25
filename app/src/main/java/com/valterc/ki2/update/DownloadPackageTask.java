package com.valterc.ki2.update;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.valterc.ki2.data.update.DownloadedPackageInfo;
import com.valterc.ki2.data.update.ReleaseInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

import javax.net.ssl.HttpsURLConnection;

import timber.log.Timber;

public class DownloadPackageTask implements Callable<DownloadedPackageInfo> {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_REDIRECTS = 5;
    private static final long MAX_PACKAGE_SIZE_BYTES = 50L * 1024L * 1024L;
    private static final String ALLOWED_INITIAL_HOST = "github.com";
    private static final String ALLOWED_INITIAL_PATH_PREFIX = "/robterheine/ki2/releases/download/";
    private static final String ALLOWED_REDIRECT_HOST_SUFFIX = ".githubusercontent.com";
    private static final String UPDATES_CACHE_SUBDIR = "updates";
    private static final String FIXED_PACKAGE_FILENAME = "ki2-update.apk";

    private final Context context;
    private final ReleaseInfo releaseInfo;
    private final Consumer<Float> progressListener;

    public DownloadPackageTask(Context context, ReleaseInfo releaseInfo, Consumer<Float> progressListener) {
        this.context = context;
        this.releaseInfo = releaseInfo;
        this.progressListener = progressListener;
    }

    static boolean isValidInitialDownloadUrl(@Nullable String urlString) {
        URI uri = parseHttpsUri(urlString);
        if (uri == null) {
            return false;
        }

        String host = uri.getHost().toLowerCase(Locale.US);
        if (!ALLOWED_INITIAL_HOST.equals(host)) {
            return false;
        }

        String path = uri.getRawPath();
        if (path == null || path.contains("..")) {
            return false;
        }

        return path.toLowerCase(Locale.US).startsWith(ALLOWED_INITIAL_PATH_PREFIX);
    }

    static boolean isValidRedirectUrl(@Nullable String urlString) {
        URI uri = parseHttpsUri(urlString);
        if (uri == null) {
            return false;
        }

        String host = uri.getHost().toLowerCase(Locale.US);
        if (ALLOWED_INITIAL_HOST.equals(host)) {
            return true;
        }

        return host.endsWith(ALLOWED_REDIRECT_HOST_SUFFIX)
                && host.length() > ALLOWED_REDIRECT_HOST_SUFFIX.length()
                && !host.startsWith(".");
    }

    @Nullable
    private static URI parseHttpsUri(@Nullable String urlString) {
        if (urlString == null || urlString.isEmpty()) {
            return null;
        }

        try {
            URI uri = new URI(urlString);
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return null;
            }
            if (uri.getRawUserInfo() != null) {
                return null;
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return null;
            }
            int port = uri.getPort();
            if (port != -1 && port != 443) {
                return null;
            }
            return uri;
        } catch (Exception e) {
            return null;
        }
    }

    @NonNull
    @Override
    public DownloadedPackageInfo call() throws Exception {
        if (releaseInfo == null || releaseInfo.getPackageUrl() == null) {
            throw new IOException("Release package URL is missing");
        }

        String currentUrl = releaseInfo.getPackageUrl();
        if (!isValidInitialDownloadUrl(currentUrl)) {
            throw new IOException("Rejected untrusted update package URL");
        }

        HttpsURLConnection connection = openValidatedConnection(currentUrl);
        File packageFile = preparePackageFile();
        boolean completed = false;

        try {
            long contentLength = connection.getContentLengthLong();
            if (contentLength > MAX_PACKAGE_SIZE_BYTES) {
                throw new IOException("Update package exceeds maximum allowed size: " + contentLength);
            }

            long expectedSize = releaseInfo.getPackageSizeBytes() > 0 ? releaseInfo.getPackageSizeBytes() : contentLength;
            Timber.i("Downloading update package to %s", packageFile.getAbsolutePath());

            try (InputStream inputStream = connection.getInputStream();
                 OutputStream outputStream = new FileOutputStream(packageFile)) {
                byte[] buffer = new byte[8192];
                long totalDownloaded = 0;

                int read;
                while ((read = inputStream.read(buffer)) != -1) {
                    totalDownloaded += read;
                    if (totalDownloaded > MAX_PACKAGE_SIZE_BYTES) {
                        throw new IOException("Update package exceeded maximum allowed size during download");
                    }

                    outputStream.write(buffer, 0, read);

                    if (progressListener != null && expectedSize > 0) {
                        progressListener.accept(Math.min((float) totalDownloaded / expectedSize, 1f));
                    }
                }
                outputStream.flush();
            }

            completed = true;
            return new DownloadedPackageInfo(releaseInfo, packageFile.getAbsolutePath());
        } catch (Exception e) {
            Timber.e(e, "Unable to download release package");
            throw e;
        } finally {
            connection.disconnect();
            if (!completed && packageFile.exists() && !packageFile.delete()) {
                Timber.w("Unable to delete incomplete update package file");
            }
        }
    }

    @NonNull
    private HttpsURLConnection openValidatedConnection(@NonNull String initialUrl) throws IOException {
        String currentUrl = initialUrl;

        for (int redirectCount = 0; redirectCount <= MAX_REDIRECTS; redirectCount++) {
            URL url = new URL(currentUrl);
            URLConnection rawConnection = url.openConnection();
            if (!(rawConnection instanceof HttpsURLConnection)) {
                throw new IOException("Expected HTTPS connection for update package");
            }

            HttpsURLConnection connection = (HttpsURLConnection) rawConnection;
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);

            int responseCode = connection.getResponseCode();
            if (responseCode == HttpURLConnection.HTTP_OK) {
                return connection;
            }

            if (isRedirect(responseCode)) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();

                if (location == null || location.isEmpty()) {
                    throw new IOException("Redirect response missing Location header");
                }
                if (redirectCount == MAX_REDIRECTS) {
                    throw new IOException("Too many redirects while downloading update package");
                }

                String nextUrl = new URL(url, location).toString();
                if (!isValidRedirectUrl(nextUrl)) {
                    throw new IOException("Rejected redirect to untrusted host");
                }
                currentUrl = nextUrl;
                continue;
            }

            connection.disconnect();
            throw new IOException("Server returned code: " + responseCode + " for update download");
        }

        throw new IOException("Too many redirects while downloading update package");
    }

    private static boolean isRedirect(int responseCode) {
        return responseCode == HttpURLConnection.HTTP_MOVED_PERM
                || responseCode == HttpURLConnection.HTTP_MOVED_TEMP
                || responseCode == HttpURLConnection.HTTP_SEE_OTHER
                || responseCode == 307
                || responseCode == 308;
    }

    @NonNull
    private File preparePackageFile() throws IOException {
        File updatesDir = new File(context.getCacheDir(), UPDATES_CACHE_SUBDIR);
        if (updatesDir.exists() && !updatesDir.isDirectory()) {
            if (!updatesDir.delete()) {
                throw new IOException("Update cache path is a file and cannot be deleted");
            }
        }
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            throw new IOException("Unable to create update cache directory");
        }

        File packageFile = new File(updatesDir, FIXED_PACKAGE_FILENAME);
        if (packageFile.exists() && !packageFile.delete()) {
            throw new IOException("Unable to clear previous update package file");
        }
        return packageFile;
    }

}
