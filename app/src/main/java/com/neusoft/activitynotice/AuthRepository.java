package com.neusoft.activitynotice;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 登录、验证码和 Token 刷新。所有网络方法都必须在线程中调用。
 */
public class AuthRepository {
    private static final String CAPTCHA_TYPE = "blockPuzzle";
    private static final String API_LOGIN = ApiClient.API + "/system/auth/login";
    private static final String API_CAPTCHA_GET = ApiClient.API + "/system/captcha/get?e=1";
    private static final String API_CAPTCHA_CHECK = ApiClient.API + "/system/captcha/check";
    private static final String API_REFRESH = ApiClient.API + "/system/auth/refresh-token";
    private static final String API_TENANT_BY_NAME = ApiClient.API + "/system/tenant/get-id-by-name?name=";

    private final Context context;
    private final SessionManager session;

    public AuthRepository(Context context) {
        this.context = context.getApplicationContext();
        this.session = new SessionManager(this.context);
    }

    public static class CaptchaChallenge {
        public Bitmap background;
        public Bitmap jigsaw;
        public String token;
        public String secretKey;
        public String tenantId;
        public String error;
    }

    public static class CaptchaResult {
        public boolean success;
        public String captchaVerification;
        public String message;
    }

    public static class LoginResult {
        public boolean success;
        public String message;
        public boolean sessionExpired;
    }

    public String resolveTenantId(String tenantName) {
        if (tenantName == null || tenantName.isEmpty()) return "";
        try {
            String url = API_TENANT_BY_NAME + URLEncoder.encode(tenantName, "UTF-8");
            ApiClient.Response response = ApiClient.get(url, null, null);
            if (response.json == null) return "";
            int code = response.json.optInt("code", -1);
            if (code != 0 && code != 200) return "";
            Object data = response.json.opt("data");
            if (data == null || data == JSONObject.NULL) return "";
            if (data instanceof String || data instanceof Number) {
                return String.valueOf(data);
            }
            if (data instanceof JSONObject) {
                JSONObject object = (JSONObject) data;
                String id = object.optString("id", "");
                if (!id.isEmpty()) return id;
                id = object.optString("tenantId", "");
                if (!id.isEmpty()) return id;
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    public CaptchaChallenge fetchCaptcha(String tenantId) {
        CaptchaChallenge challenge = new CaptchaChallenge();
        challenge.tenantId = tenantId;
        try {
            JSONObject body = new JSONObject();
            body.put("captchaType", CAPTCHA_TYPE);
            ApiClient.Response response = ApiClient.post(API_CAPTCHA_GET, null, tenantId, body);
            if (response.json == null) {
                challenge.error = response.error == null ? "验证码请求失败" : response.error;
                return challenge;
            }
            String repCode = response.json.has("repCode")
                    ? response.json.optString("repCode", "") : response.json.optString("code", "");
            if (!("0000".equals(repCode) || "200".equals(repCode) || "0".equals(repCode))) {
                String msg = response.json.optString("repMsg", "");
                if (msg.isEmpty()) msg = response.json.optString("msg", "验证码获取失败");
                challenge.error = msg;
                return challenge;
            }
            JSONObject data = response.json.optJSONObject("repData");
            if (data == null) {
                challenge.error = "验证码数据为空";
                return challenge;
            }
            challenge.token = data.optString("token", "");
            String encryptedSecret = data.optString("secretKey", "");
            challenge.secretKey = CryptoUtils.decryptSecretKey(encryptedSecret);
            if (challenge.secretKey.isEmpty()) {
                // 极少数情况下平台可能返回未加密的 key，保留兜底。
                challenge.secretKey = encryptedSecret;
            }
            challenge.background = decodeImage(data.optString("originalImageBase64", ""));
            challenge.jigsaw = decodeImage(data.optString("jigsawImageBase64", ""));
            if (challenge.background == null || challenge.jigsaw == null) {
                challenge.error = "验证码图片解析失败";
                return challenge;
            }
            if (challenge.token.isEmpty()) {
                challenge.error = "验证码 token 为空";
            }
            return challenge;
        } catch (Exception e) {
            challenge.error = e.getMessage() == null ? "验证码异常" : e.getMessage();
            return challenge;
        }
    }

    public CaptchaResult verifyCaptcha(CaptchaChallenge challenge, float x) {
        CaptchaResult result = new CaptchaResult();
        if (challenge == null || challenge.token.isEmpty() || challenge.secretKey.isEmpty()) {
            result.message = "验证码已失效，请刷新";
            return result;
        }
        try {
            int pointX = Math.round(x);
            String pointJson = "{\"x\":" + pointX + ",\"y\":5}";
            String encryptedPoint = CryptoUtils.aesEcbPkcs7Encrypt(pointJson, challenge.secretKey);
            if (encryptedPoint.isEmpty()) {
                result.message = "验证码校验参数生成失败";
                return result;
            }
            JSONObject body = new JSONObject();
            body.put("captchaType", CAPTCHA_TYPE);
            body.put("pointJson", encryptedPoint);
            body.put("token", challenge.token);
            ApiClient.Response response = ApiClient.post(
                    API_CAPTCHA_CHECK, null, challenge.tenantId, body);
            if (response.json == null) {
                result.message = response.error == null ? "验证码校验失败" : response.error;
                return result;
            }
            boolean okCode;
            if (response.json.has("repCode")) {
                okCode = "0000".equals(response.json.optString("repCode", ""));
            } else {
                String c = response.json.optString("code", "");
                okCode = "200".equals(c) || "0".equals(c);
            }
            if (!okCode) {
                String msg = response.json.optString("repMsg", "");
                if (msg.isEmpty()) msg = response.json.optString("msg", "验证码不正确");
                result.message = msg;
                return result;
            }
            String plain = challenge.token + "---" + pointJson;
            String verification = CryptoUtils.aesEcbPkcs7Encrypt(plain, challenge.secretKey);
            if (verification.isEmpty()) {
                result.message = "登录凭证生成失败";
                return result;
            }
            result.success = true;
            result.captchaVerification = verification;
            return result;
        } catch (Exception e) {
            result.message = e.getMessage() == null ? "验证码校验异常" : e.getMessage();
            return result;
        }
    }

    public LoginResult login(String tenantName, String username, String password,
                             String captchaVerification, String tenantId) {
        LoginResult result = new LoginResult();
        try {
            String encryptedPassword = CryptoUtils.encryptPassword(password);
            if (encryptedPassword.isEmpty()) {
                result.message = "密码加密失败";
                return result;
            }
            JSONObject body = new JSONObject();
            body.put("tenantName", tenantName == null ? "" : tenantName);
            body.put("username", username == null ? "" : username);
            body.put("password", encryptedPassword);
            body.put("captchaVerification", captchaVerification == null ? "" : captchaVerification);
            body.put("isPasswordEncrypt", true);
            body.put("rememberMe", true);

            ApiClient.Response response = ApiClient.post(API_LOGIN, null, tenantId, body);
            if (response.json == null) {
                result.message = response.error == null ? "登录请求失败" : response.error;
                return result;
            }
            int code = response.json.optInt("code", -1);
            if (code == 401 || code == 302 || code == -1) {
                result.sessionExpired = true;
                result.message = response.json.optString("msg", "登录已失效");
                return result;
            }
            if (code != 0 && code != 200) {
                result.message = response.json.optString("msg", "登录失败");
                return result;
            }
            JSONObject data = response.json.optJSONObject("data");
            if (data == null) {
                result.message = "登录返回数据为空";
                return result;
            }
            String access = data.optString("accessToken", "");
            String refresh = data.optString("refreshToken", "");
            if (access.isEmpty()) {
                result.message = "登录未返回 Token";
                return result;
            }
            session.saveLogin(access, refresh, tenantId, tenantName, username);
            result.success = true;
            result.message = "登录成功";
            return result;
        } catch (Exception e) {
            result.message = e.getMessage() == null ? "登录异常" : e.getMessage();
            return result;
        }
    }

    public boolean refreshToken() {
        String refresh = session.getRefreshToken();
        String tenant = session.getTenantId();
        if (refresh.isEmpty() || tenant.isEmpty()) return false;
        try {
            String url = API_REFRESH + "?refreshToken="
                    + URLEncoder.encode(refresh, StandardCharsets.UTF_8.name());
            ApiClient.Response response = ApiClient.post(url, null, tenant, null);
            if (response.json == null) return false;
            int code = response.json.optInt("code", -1);
            if (code != 0 && code != 200) return false;
            JSONObject data = response.json.optJSONObject("data");
            if (data == null) return false;
            String access = data.optString("accessToken", "");
            String newRefresh = data.optString("refreshToken", "");
            if (access.isEmpty()) return false;
            session.updateAccessToken(access, newRefresh);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isLoggedIn() {
        return session.isLoggedIn();
    }

    private Bitmap decodeImage(String base64) {
        if (base64 == null || base64.isEmpty()) return null;
        try {
            int comma = base64.indexOf(',');
            if (comma >= 0) base64 = base64.substring(comma + 1);
            byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            return null;
        }
    }
}
