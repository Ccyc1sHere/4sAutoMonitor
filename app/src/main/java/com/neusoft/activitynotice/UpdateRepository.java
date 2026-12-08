package com.neusoft.activitynotice;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 从 GitHub Releases 检查更新并下载 APK。
 * 仅支持公开仓库；不需要在 App 内放置 Token。
 */
public final class UpdateRepository {
    private static final String API_URL =
            "https://api.github.com/repos/Ccyc1sHere/4sAutoMonitor/releases/latest";
    private static final String UA = "4sAutoNotice-Update/1.0";

    private UpdateRepository() {
    }

    public static class UpdateInfo {
        public boolean available;
        public boolean noRelease;
        public boolean error;
        public String versionName = "";
        public int versionCode;
        public String title = "";
        public String changelog = "";
        public String assetName = "";
        public String downloadUrl = "";
        public long size;
        public String message = "";
    }

    public interface ProgressListener {
        void onProgress(int percent, long downloaded, long total);
    }

    public static UpdateInfo check(Context context) {
        UpdateInfo info = new UpdateInfo();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(API_URL).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", UA);

            int http = conn.getResponseCode();
            if (http == 404) {
                info.noRelease = true;
                info.message = "暂无正式发布版本";
                return info;
            }
            InputStream input = http >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = read(input);
            if (http < 200 || http >= 300) {
                info.error = true;
                info.message = "GitHub 返回 " + http + "：" + shortMessage(body);
                return info;
            }

            JSONObject release = new JSONObject(body);
            String tag = release.optString("tag_name", "");
            info.title = release.optString("name", "");
            info.changelog = release.optString("body", "");

            int[] parsed = parseVersion(tag);
            if (parsed.length < 2) {
                info.error = true;
                info.message = "无法解析版本号：" + tag;
                return info;
            }
            int nameParts = Math.min(parsed.length, 3);
            StringBuilder versionName = new StringBuilder();
            for (int i = 0; i < nameParts; i++) {
                if (i > 0) versionName.append('.');
                versionName.append(parsed[i]);
            }
            info.versionName = versionName.toString();
            // 四段式 tag 才把第四段当作 versionCode，例如 v1.9.2.13
            info.versionCode = parsed.length >= 4 ? parsed[3] : 0;

            JSONArray assets = release.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null) continue;
                    String name = asset.optString("name", "");
                    String url = asset.optString("browser_download_url", "");
                    if (name.toLowerCase().endsWith(".apk") && !url.isEmpty()) {
                        info.assetName = name;
                        info.downloadUrl = url;
                        info.size = asset.optLong("size", 0);
                        break;
                    }
                }
            }
            if (info.downloadUrl.isEmpty()) {
                info.error = true;
                info.message = "最新 Release 未找到 APK 安装包";
                return info;
            }

            PackageInfo local = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            boolean newerByCode = info.versionCode > 0 && info.versionCode > local.versionCode;
            boolean newerByName = compareVersion(info.versionName, local.versionName) > 0;
            info.available = newerByCode || newerByName;
            info.message = info.available ? "发现新版本" : "已是最新版本";
            return info;
        } catch (Exception e) {
            info.error = true;
            info.message = e.getMessage() == null ? "检查更新失败" : e.getMessage();
            return info;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static class DownloadCanceledException extends Exception {
        public DownloadCanceledException() {
            super("下载已取消");
        }
    }

    public static File download(Context context, UpdateInfo info, ProgressListener listener)
            throws Exception {
        return download(context, info, listener, new AtomicBoolean(false));
    }

    public static File download(Context context, UpdateInfo info, ProgressListener listener,
                                AtomicBoolean canceled) throws Exception {
        if (info == null || info.downloadUrl.isEmpty()) {
            throw new IllegalStateException("下载地址为空");
        }
        File dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) dir = context.getCacheDir();
        if (dir != null && !dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        File baseDir = dir == null ? context.getCacheDir() : dir;
        File finalFile = new File(baseDir, "app-update.apk");
        File tempFile = new File(baseDir, "app-update.apk.part");
        if (tempFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            tempFile.delete();
        }

        HttpURLConnection conn = null;
        boolean success = false;
        try {
            conn = (HttpURLConnection) new URL(info.downloadUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", UA);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("下载失败 HTTP " + code);
            }
            long total = info.size > 0 ? info.size : conn.getContentLengthLong();
            long downloaded = 0;
            int lastPercent = -1;
            byte[] buffer = new byte[16 * 1024];
            InputStream input = null;
            FileOutputStream output = null;
            try {
                input = conn.getInputStream();
                output = new FileOutputStream(tempFile);
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (canceled != null && canceled.get()) {
                        throw new DownloadCanceledException();
                    }
                    output.write(buffer, 0, read);
                    downloaded += read;
                    int percent = total > 0 ? (int) (downloaded * 100 / total) : 0;
                    if (percent != lastPercent && listener != null) {
                        lastPercent = percent;
                        listener.onProgress(percent, downloaded, total);
                    }
                }
            } finally {
                if (output != null) output.close();
                if (input != null) input.close();
            }
            if (canceled != null && canceled.get()) {
                throw new DownloadCanceledException();
            }
            if (total > 0 && downloaded < total * 0.95) {
                throw new IllegalStateException("下载不完整");
            }
            if (!tempFile.exists() || tempFile.length() < 1000) {
                throw new IllegalStateException("安装包异常");
            }
            if (finalFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                finalFile.delete();
            }
            if (!tempFile.renameTo(finalFile)) {
                throw new IllegalStateException("安装包保存失败");
            }
            success = true;
            return finalFile;
        } finally {
            if (conn != null) conn.disconnect();
            if (!success && tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
        }
    }

    private static int[] parseVersion(String tag) {
        if (tag == null) return new int[0];
        String value = tag.trim();
        if (value.startsWith("v") || value.startsWith("V")) value = value.substring(1);
        String[] parts = value.split("[.\\-_]");
        int[] result = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String number = parts[i].replaceAll("\\D", "");
            if (number.isEmpty()) return new int[0];
            try {
                result[i] = Integer.parseInt(number);
            } catch (Exception e) {
                return new int[0];
            }
        }
        return result;
    }

    private static int compareVersion(String a, String b) {
        int[] left = parseVersion(a);
        int[] right = parseVersion(b);
        int len = Math.max(left.length, right.length);
        for (int i = 0; i < len; i++) {
            int av = i < left.length ? left[i] : 0;
            int bv = i < right.length ? right[i] : 0;
            if (av > bv) return 1;
            if (av < bv) return -1;
        }
        return 0;
    }

    private static String read(InputStream input) throws Exception {
        if (input == null) return "";
        BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();
        return sb.toString();
    }

    private static String shortMessage(String body) {
        if (body == null || body.isEmpty()) return "未知错误";
        try {
            JSONObject obj = new JSONObject(body);
            return obj.optString("message", body.length() > 120 ? body.substring(0, 120) : body);
        } catch (Exception e) {
            return body.length() > 120 ? body.substring(0, 120) : body;
        }
    }
}
