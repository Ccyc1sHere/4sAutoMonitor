package com.neusoft.activitynotice;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.Serializable;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 活动数据仓库。统一处理登录失效、Token 刷新、离线缓存、详情和报名。
 */
public class ActivityRepository {
    public static final String BASE = ApiClient.BASE;
    private static final String API_ACTIVITIES = ApiClient.API + "/activities/info/activitySquare";
    private static final String API_DETAIL = ApiClient.API + "/activities/info/basicInfo";
    private static final String API_CONFIG = ApiClient.API + "/activities/config/listByType/";
    private static final String API_REGISTER = ApiClient.API + "/activities/student/register/add";
    private static final String API_CANCEL = ApiClient.API + "/activities/student/register/cancel";
    private static final String API_REGISTER_DETAIL =
            ApiClient.API + "/activities/student/register/studentregisterdetail";

    private final Context context;
    private final PrefsManager prefs;
    private final SessionManager session;
    private final AuthRepository auth;
    private final SessionRecoveryManager recovery;
    private int lastTotal;
    /** 详情缓存有效期：12 小时 */
    private static final long DETAIL_CACHE_TTL = 12 * 60 * 60 * 1000L;
    /** 单次补全最多请求的详情数量 */
    private static final int ENRICH_MAX_FETCH = 30;
    /** 补全请求之间的间隔，避免连续打接口 */
    private static final long ENRICH_INTERVAL_MS = 150L;

    public ActivityRepository(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new PrefsManager(this.context);
        this.session = new SessionManager(this.context);
        this.auth = new AuthRepository(this.context);
        this.recovery = SessionRecoveryManager.get(this.context);
    }

    public static class ScanResult {
        public boolean success;
        public boolean sessionExpired;
        public String message;
        public List<ActivityItem> newActivities;
        public List<StatusChange> statusChanges;
        public int totalCount;
    }

    public static class StatusChange {
        public ActivityItem item;
        public String oldStatus;
        public String newStatus;
    }

    public static class ApiResult {
        public boolean success;
        public boolean sessionExpired;
        public String message;
        public int code;
    }

    public static class ActivityItem implements Serializable {
        private static final long serialVersionUID = 1L;

        public String id = "";
        public String name = "";
        public String type = "";
        public String org = "";
        public String admin = "";
        public String signupStart = "";
        public String signupEnd = "";
        public String status = "";
        public boolean full;
        public boolean registerFlag;
        public boolean cancelRegisterFlag;
        public String registerId = "";
        public String registerAndLimitPeople = "";
        public String limitPeople = "0";
        public int peopleNum;
        public String logoPath = "";
        /** 活动开始/结束时间（毫秒时间戳） */
        public long activityStart;
        public long activityEnd;
        /** 报名开始/结束时间（毫秒时间戳） */
        public long registerStart;
        public long registerEnd;
        /** 签到时间（毫秒时间戳），为 0 表示该活动没有签到 */
        public long signStart;
        public long signEnd;
        /** 签退时间（毫秒时间戳） */
        public long signOutStart;
        public long signOutEnd;
        /** 学分 */
        public String credits = "";
        /** 活动地点 */
        public String place = "";
        /** 发布时间（毫秒时间戳），用于排序 */
        public long publishTime;
        /** 已格式化的展示文本 */
        public String signupText = "";
        public String activityText = "";
        public String signText = "";
        public String placeText = "";
        public String limitText = "";
    }

    public static class ConfigItem {
        public String id = "";
        public String name = "";
    }

    public static class Criteria {
        public String rewardName = "";
        public String credits = "";
        public String remark = "";
    }

    public static class FileInfo {
        public String fileId = "";
        public String fileName = "";
    }

    public static class ActivityDetail {
        public String infoId = "";
        public String name = "";
        public String categoryId = "";
        public String levelId = "";
        public String categoryName = "";
        public String levelName = "";
        public String sponsorName = "";
        public String undertakeNames = "";
        public String adminName = "";
        public String adminPhone = "";
        public String place = "";
        public String introduction = "";
        public String logoPath = "";
        public String creditCap = "";
        public long registerStart;
        public long registerEnd;
        public long activityStart;
        public long activityEnd;
        public long signInStart;
        public long signInEnd;
        public long signOutStart;
        public long signOutEnd;
        public String registerWay = "";
        public String registerCheck = "";
        public String ifAudit = "0";
        public String limitPeople = "0";
        public int peopleNum;
        public String registerApprovalFlag = "0";
        public String attendDept = "0";
        public String attendYear = "0";
        public String deptNames = "";
        public String yearNames = "";
        public List<Criteria> criteriaList = new ArrayList<>();
        public List<FileInfo> fileList = new ArrayList<>();
        public List<String> itemList = new ArrayList<>();
    }

    public static class RegisterDetail {
        public String activityName = "";
        public String createBy = "";
        public long registerTime;
        public String checkInfo = "";
    }

    public int getLastTotal() {
        return lastTotal;
    }

    public List<ActivityItem> fetchActivities(String status) {
        String url = API_ACTIVITIES + "?current=1&size=9999999&total=0&status="
                + (status == null ? "" : Uri.encode(status)) + "&activityName=";
        JSONObject json = authGet(url);
        if (json == null) return loadFromCache();
        int code = ApiClient.code(json);
        if (code != 0 && code != 200) return loadFromCache();
        try {
            prefs.setCache(json.toString());
            List<ActivityItem> items = parseActivities(json);
            return items;
        } catch (Exception e) {
            return loadFromCache();
        }
    }

    public synchronized ScanResult scan() {
        ScanResult result = new ScanResult();
        result.newActivities = new ArrayList<>();
        result.statusChanges = new ArrayList<>();
        result.success = false;
        result.sessionExpired = false;

        JSONObject json = authGet(API_ACTIVITIES
                + "?current=1&size=9999999&total=0&status=&activityName=");
        if (json == null) {
            result.message = recovery.isPaused() ? "登录已失效" : "网络请求失败";
            result.sessionExpired = recovery.isPaused();
            return result;
        }
        try {
            int code = json.optInt("code", -1);
            if (code == 401 || code == 302 || code == -1) {
                result.message = "登录已过期";
                result.sessionExpired = true;
                recovery.onAuthExpired();
                return result;
            }
            if (code != 0 && code != 200) {
                result.message = json.optString("msg", "接口返回异常");
                return result;
            }
            List<ActivityItem> items = parseActivities(json);
            result.totalCount = items.size();
            prefs.setCache(json.toString());

            Set<String> known = parseKnownIds(prefs.getKnownIds());
            Map<String, String> knownStatuses = parseKnownStatuses(prefs.getKnownStatuses());
            boolean firstScan = known.isEmpty();
            List<ActivityItem> newItems = new ArrayList<>();
            List<StatusChange> changes = new ArrayList<>();
            for (ActivityItem item : items) {
                if (!known.contains(item.id)) {
                    known.add(item.id);
                    if (!firstScan) newItems.add(item);
                } else {
                    String oldStatus = knownStatuses.get(item.id);
                    if (oldStatus != null && !oldStatus.equals(item.status)) {
                        StatusChange change = new StatusChange();
                        change.item = item;
                        change.oldStatus = oldStatus;
                        change.newStatus = item.status;
                        changes.add(change);
                    }
                }
                knownStatuses.put(item.id, item.status);
            }
            prefs.setKnownIds(String.join(",", known));
            prefs.setKnownStatuses(statusesToJson(knownStatuses));
            result.newActivities = newItems;
            result.statusChanges = changes;
            result.success = true;
            result.message = "成功";
            return result;
        } catch (Exception e) {
            result.message = "解析失败: " + e.getMessage();
            return result;
        }
    }

    public ActivityDetail fetchDetail(String infoId) {
        if (infoId == null || infoId.isEmpty()) return null;
        JSONObject json = authGet(API_DETAIL + "?infoId=" + Uri.encode(infoId));
        if (json == null) return null;
        int code = ApiClient.code(json);
        if (code != 0 && code != 200) return null;
        JSONObject data = json.optJSONObject("data");
        if (data == null) return null;
        return parseDetail(data);
    }

    public List<ConfigItem> fetchConfigList(String type) {
        List<ConfigItem> list = new ArrayList<>();
        JSONObject json = authGet(API_CONFIG + Uri.encode(type) + "/-1");
        if (json == null) return list;
        Object data = json.opt("data");
        JSONArray array = null;
        if (data instanceof JSONArray) {
            array = (JSONArray) data;
        } else if (data instanceof JSONObject) {
            JSONObject object = (JSONObject) data;
            array = object.optJSONArray("records");
            if (array == null) array = object.optJSONArray("list");
            if (array == null) array = object.optJSONArray("rows");
        }
        if (array == null) return list;
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) continue;
            ConfigItem item = new ConfigItem();
            item.id = firstNonEmpty(o, "id", "configId");
            item.name = firstNonEmpty(o, "configName", "name", "label");
            if (!item.id.isEmpty()) list.add(item);
        }
        return list;
    }

    public ApiResult register(String infoId) {
        ApiResult result = new ApiResult();
        JSONObject json = authGet(API_REGISTER + "?infoId=" + Uri.encode(infoId));
        if (json == null) {
            result.sessionExpired = recovery.isPaused();
            result.message = result.sessionExpired ? "登录已失效" : "报名请求失败";
            return result;
        }
        result.code = json.optInt("code", -1);
        result.success = result.code == 0 || result.code == 200;
        result.message = json.optString("msg", result.success ? "报名成功" : "报名失败");
        if (result.code == 401 || result.code == 302 || result.code == -1) {
            result.sessionExpired = true;
            recovery.onAuthExpired();
        }
        return result;
    }

    public ApiResult cancelRegister(String registerId) {
        ApiResult result = new ApiResult();
        JSONObject json = authGet(API_CANCEL + "?registerId=" + Uri.encode(registerId));
        if (json == null) {
            result.sessionExpired = recovery.isPaused();
            result.message = result.sessionExpired ? "登录已失效" : "取消报名请求失败";
            return result;
        }
        result.code = json.optInt("code", -1);
        result.success = result.code == 0 || result.code == 200;
        result.message = json.optString("msg", result.success ? "取消成功" : "取消失败");
        if (result.code == 401 || result.code == 302 || result.code == -1) {
            result.sessionExpired = true;
            recovery.onAuthExpired();
        }
        return result;
    }

    public RegisterDetail fetchRegisterDetail(String registerId, int flag) {
        if (registerId == null || registerId.isEmpty()) return null;
        JSONObject json = authGet(API_REGISTER_DETAIL
                + "?registerId=" + Uri.encode(registerId) + "&flag=" + flag);
        if (json == null) return null;
        JSONObject data = json.optJSONObject("data");
        if (data == null) return null;
        RegisterDetail detail = new RegisterDetail();
        detail.activityName = data.optString("activityName", "");
        detail.createBy = data.optString("createBy", "");
        detail.registerTime = data.optLong("registerTime", 0);
        detail.checkInfo = data.optString("checkInfo", "");
        return detail;
    }

    public List<ActivityItem> loadFromCache() {
        List<ActivityItem> result = new ArrayList<>();
        String json = prefs.getCacheJson();
        if (json == null || json.isEmpty()) return result;
        try {
            JSONObject object = new JSONObject(json);
            return parseActivities(object);
        } catch (Exception ignored) {
        }
        return result;
    }

    public long getCacheTime() {
        return prefs.getCacheTime();
    }

    private JSONObject authGet(String url) {
        String token = session.getAccessToken();
        if (token.isEmpty()) {
            recovery.onAuthExpired();
            return null;
        }
        ApiClient.Response response = ApiClient.get(url, token, session.getTenantId());
        JSONObject json = response.json;
        if (json != null && ApiClient.isSessionExpired(json)) {
            if (auth.refreshToken()) {
                response = ApiClient.get(url, session.getAccessToken(), session.getTenantId());
                json = response.json;
            }
        }
        if (json != null && ApiClient.isSessionExpired(json)) {
            recovery.onAuthExpired();
            return null;
        }
        if (json == null) {
            // 网络错误/网关错误不能当成登录失效，否则会误暂停监控。
            if (response.httpCode == 401) {
                recovery.onAuthExpired();
            }
            return null;
        }
        return json;
    }

    private List<ActivityItem> parseActivities(JSONObject obj) {
        List<ActivityItem> list = new ArrayList<>();
        JSONArray arr = null;
        Object dataObj = obj.opt("data");
        if (dataObj instanceof JSONArray) {
            arr = (JSONArray) dataObj;
        } else if (dataObj instanceof JSONObject) {
            JSONObject data = (JSONObject) dataObj;
            arr = data.optJSONArray("records");
            if (arr == null) arr = data.optJSONArray("list");
            if (arr == null) arr = data.optJSONArray("rows");
            lastTotal = data.optInt("total", arr == null ? 0 : arr.length());
        }
        if (arr == null) return list;
        if (lastTotal <= 0) lastTotal = arr.length();

        SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            ActivityItem item = new ActivityItem();
            item.id = String.valueOf(o.opt("infoId") != null ? o.opt("infoId")
                    : o.opt("id") != null ? o.opt("id") : "");
            item.name = firstNonEmpty(o, "activityName", "name", "activeName", "title");
            item.type = firstNonEmpty(o, "activityCategoryName", "activityTypeName", "typeName");
            item.org = firstNonEmpty(o, "sponsorName", "deptName", "orgName");
            item.admin = firstNonEmpty(o, "adminName", "managerName");
            long start = o.optLong("registerStartTime", 0);
            long end = o.optLong("registerEndTime", 0);
            item.signupStart = start > 0 ? sdf.format(new Date(start)) : "";
            item.signupEnd = end > 0 ? sdf.format(new Date(end)) : "";
            item.registerStart = start;
            item.registerEnd = end;
            item.signupText = formatRange(start, end, sdf);
            item.status = firstNonEmpty(o, "status", "statusName");
            item.logoPath = firstNonEmpty(o, "logoPath", "logo");
            item.registerId = firstNonEmpty(o, "regisgerId", "registerId");
            item.registerAndLimitPeople = firstNonEmpty(o, "registerAndLimitPeople");
            item.limitPeople = firstNonEmpty(o, "limitPeople");
            item.peopleNum = o.optInt("peopleNum", 0);
            item.registerFlag = optBoolean(o, "registerFlag");
            item.cancelRegisterFlag = optBoolean(o, "cancelRegisterFlag");
            String limit = item.registerAndLimitPeople;
            item.full = limit.contains("已满") || (limit.contains("/") && isFull(limit));
            item.activityStart = optLongAny(o, "activityStartTime", "activityBeginTime");
            item.activityEnd = optLongAny(o, "activityEndTime", "activityFinishTime");
            item.signStart = optLongAny(o, "signInStartTime", "signStartTime", "checkInStartTime");
            item.signEnd = optLongAny(o, "signInEndTime", "signEndTime", "checkInEndTime");
            item.signOutStart = optLongAny(o, "signOutStartTime", "signoutStartTime");
            item.signOutEnd = optLongAny(o, "signOutEndTime", "signoutEndTime");
            item.credits = firstNonEmpty(o, "credits", "credit", "activityCredit", "creditCap");
            item.place = firstNonEmpty(o, "activityPlace", "place", "activityAddress", "address");
            item.publishTime = optLongAny(o, "publishTime", "createTime", "releaseTime",
                    "publishDate", "createDate");
            item.activityText = formatRange(item.activityStart, item.activityEnd, sdf);
            item.signText = formatRange(item.signStart, item.signEnd, sdf);
            if (item.signText.isEmpty()) {
                item.signText = formatRange(item.signOutStart, item.signOutEnd, sdf);
            }
            item.placeText = item.place;
            item.limitText = buildLimitText(item);
            list.add(item);
        }
        return list;
    }

    private ActivityDetail parseDetail(JSONObject data) {
        ActivityDetail detail = new ActivityDetail();
        detail.infoId = firstNonEmpty(data, "infoId");
        detail.name = firstNonEmpty(data, "activityName");
        detail.categoryId = firstNonEmpty(data, "activityCategory");
        detail.levelId = firstNonEmpty(data, "activityLevel");
        detail.sponsorName = firstNonEmpty(data, "sponsorName");
        detail.adminName = firstNonEmpty(data, "adminName");
        detail.adminPhone = firstNonEmpty(data, "adminPhone");
        detail.place = firstNonEmpty(data, "activityPlace");
        detail.introduction = firstNonEmpty(data, "activityIntroduction");
        detail.logoPath = firstNonEmpty(data, "logoPath");
        detail.creditCap = firstNonEmpty(data, "creditCap");
        detail.registerStart = data.optLong("registerStartTime", 0);
        detail.registerEnd = data.optLong("registerEndTime", 0);
        detail.activityStart = data.optLong("activityStartTime", 0);
        detail.activityEnd = data.optLong("activityEndTime", 0);
        detail.signInStart = data.optLong("signInStartTime", 0);
        detail.signInEnd = data.optLong("signInEndTime", 0);
        detail.signOutStart = data.optLong("signOutStartTime", 0);
        detail.signOutEnd = data.optLong("signOutEndTime", 0);
        detail.registerWay = firstNonEmpty(data, "registerWay");
        detail.registerCheck = firstNonEmpty(data, "registerCheck");
        detail.ifAudit = firstNonEmpty(data, "ifAudit");
        detail.limitPeople = firstNonEmpty(data, "limitPeople");
        detail.peopleNum = data.optInt("peopleNum", 0);
        detail.registerApprovalFlag = firstNonEmpty(data, "registerApprovalFlag");
        detail.attendDept = firstNonEmpty(data, "attendDept");
        detail.attendYear = firstNonEmpty(data, "attendYear");

        detail.undertakeNames = joinNames(data.optJSONArray("undertakeDeptList"), "deptName");
        detail.deptNames = joinNames(data.optJSONArray("deptList"), "deptName");
        detail.yearNames = joinNames(data.optJSONArray("yearList"), "year");

        JSONArray criteria = data.optJSONArray("criteriaList");
        if (criteria != null) {
            for (int i = 0; i < criteria.length(); i++) {
                JSONObject o = criteria.optJSONObject(i);
                if (o == null) continue;
                Criteria c = new Criteria();
                c.rewardName = firstNonEmpty(o, "activityRewardName", "rewardName");
                c.credits = firstNonEmpty(o, "credits", "credit");
                c.remark = firstNonEmpty(o, "remark");
                detail.criteriaList.add(c);
            }
        }
        JSONArray files = data.optJSONArray("fileInfoTList");
        if (files != null) {
            for (int i = 0; i < files.length(); i++) {
                JSONObject o = files.optJSONObject(i);
                if (o == null) continue;
                FileInfo f = new FileInfo();
                f.fileId = firstNonEmpty(o, "fileId", "id");
                f.fileName = firstNonEmpty(o, "fileName", "name");
                if (!f.fileId.isEmpty()) detail.fileList.add(f);
            }
        }
        JSONArray items = data.optJSONArray("itemList");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                Object value = items.opt(i);
                if (value instanceof String) {
                    if (!((String) value).isEmpty()) detail.itemList.add((String) value);
                    continue;
                }
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                String name = firstNonEmpty(o, "itemName", "activityItemName", "name");
                if (!name.isEmpty()) detail.itemList.add(name);
            }
        }
        return detail;
    }

    private String joinNames(JSONArray array, String key) {
        if (array == null) return "";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) continue;
            String value = o.optString(key, "");
            if (!value.isEmpty()) names.add(value);
        }
        return String.join("、", names);
    }

    private boolean isFull(String limit) {
        try {
            String[] p = limit.split("/");
            return p.length == 2 && !p[0].trim().isEmpty()
                    && Integer.parseInt(p[0].trim()) >= Integer.parseInt(p[1].trim());
        } catch (Exception e) {
            return false;
        }
    }

    private boolean optBoolean(JSONObject o, String key) {
        Object value = o.opt(key);
        if (value instanceof Boolean) return (Boolean) value;
        return "true".equalsIgnoreCase(String.valueOf(value));
    }

    private String firstNonEmpty(JSONObject o, String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v != null && !String.valueOf(v).isEmpty() && !"null".equals(String.valueOf(v))) {
                return String.valueOf(v);
            }
        }
        return "";
    }

    private static String formatRange(long start, long end, SimpleDateFormat sdf) {
        if (start <= 0 && end <= 0) return "";
        if (start > 0 && end > 0) return sdf.format(new Date(start)) + "-" + sdf.format(new Date(end));
        return sdf.format(new Date(start > 0 ? start : end));
    }

    private static long optLongAny(JSONObject o, String... keys) {
        for (String k : keys) {
            if (!o.has(k)) continue;
            long value = o.optLong(k, 0);
            if (value > 0) return value;
            Object raw = o.opt(k);
            if (raw instanceof String) {
                try {
                    value = Long.parseLong(((String) raw).trim());
                    if (value > 0) return value;
                } catch (Exception ignored) {
                }
            }
        }
        return 0;
    }

    private static String buildLimitText(ActivityItem item) {
        String total = "";
        String joined = "";
        try {
            joined = item.registerAndLimitPeople == null ? "" : item.registerAndLimitPeople.trim();
            if (joined.contains("/")) {
                String[] parts = joined.split("/");
                if (parts.length == 2) total = parts[1].trim();
            }
            if (total.isEmpty()) {
                String limit = item.limitPeople == null ? "" : item.limitPeople.trim();
                if (!limit.isEmpty() && !"0".equals(limit) && !"1".equals(limit)) {
                    total = limit;
                }
            }
        } catch (Exception ignored) {
        }
        if (total.isEmpty()) {
            return joined.isEmpty() ? "" : "人数限额：" + joined + (item.full ? "（已满）" : "");
        }
        StringBuilder text = new StringBuilder("人数限额：").append(total).append("人");
        String joinedCount = "";
        try {
            if (joined.contains("/")) joinedCount = joined.split("/")[0].trim();
        } catch (Exception ignored) {
        }
        if (!joinedCount.isEmpty()) text.append("（已报 ").append(joinedCount).append("）");
        if (item.full) text.append("（已满）");
        return text.toString();
    }

    public interface DetailListener {
        void onDetailUpdated(ActivityItem item);

        void onComplete();
    }

    /**
     * 把缓存的详情信息（活动时间/签到/学分/地点）合并到列表数据上。
     * 列表接口本身不返回这些字段，需要按需补全并缓存，避免重复请求。
     */
    public void applyDetailCache(List<ActivityItem> items) {
        if (items == null || items.isEmpty()) return;
        JSONObject cache = loadDetailCache();
        if (cache == null || cache.length() == 0) return;
        long now = System.currentTimeMillis();
        for (ActivityItem item : items) {
            JSONObject cached = cache.optJSONObject(item.id);
            if (cached == null) continue;
            long time = cached.optLong("t", 0);
            if (time <= 0 || now - time > DETAIL_CACHE_TTL) continue;
            mergeDetail(item, cached);
        }
    }

    /** 后台补全活动详情，逐个请求并写回缓存，避免并发压垮接口。 */
    public void enrichDetails(final List<ActivityItem> items, final DetailListener listener) {
        if (items == null || items.isEmpty()) return;
        new Thread(() -> {
            JSONObject cache = loadDetailCache();
            if (cache == null) cache = new JSONObject();
            long now = System.currentTimeMillis();
            int fetched = 0;
            for (ActivityItem item : items) {
                if (fetched >= ENRICH_MAX_FETCH) break;
                // 登录已失效时立即停止补全，避免重复触发会话恢复判定
                if (recovery.isPaused()) break;
                if (item.activityStart > 0 && !item.place.isEmpty() && item.signStart > 0
                        && !item.credits.isEmpty()) {
                    continue;
                }
                JSONObject cached = cache.optJSONObject(item.id);
                if (cached != null) {
                    long time = cached.optLong("t", 0);
                    if (time > 0 && now - time <= DETAIL_CACHE_TTL) {
                        mergeDetail(item, cached);
                        if (listener != null) listener.onDetailUpdated(item);
                        continue;
                    }
                }
                ActivityDetail detail = fetchDetail(item.id);
                if (detail != null) {
                    fillItemFromDetail(item, detail);
                    putDetailCache(cache, item, now);
                    fetched++;
                    if (listener != null) listener.onDetailUpdated(item);
                }
                try {
                    Thread.sleep(ENRICH_INTERVAL_MS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            saveDetailCache(cache);
            if (listener != null) listener.onComplete();
        }, "ActivityNotice-Enrich").start();
    }

    private void fillItemFromDetail(ActivityItem item, ActivityDetail detail) {
        if (detail.activityStart > 0) item.activityStart = detail.activityStart;
        if (detail.activityEnd > 0) item.activityEnd = detail.activityEnd;
        if (detail.signInStart > 0) {
            item.signStart = detail.signInStart;
            item.signEnd = detail.signInEnd;
        }
        if (detail.signOutStart > 0) {
            item.signOutStart = detail.signOutStart;
            item.signOutEnd = detail.signOutEnd;
        }
        if (detail.place != null && !detail.place.isEmpty()) item.place = detail.place;
        String credits = "";
        if (detail.criteriaList != null) {
            StringBuilder builder = new StringBuilder();
            for (Criteria criteria : detail.criteriaList) {
                if (criteria.credits == null || criteria.credits.trim().isEmpty()) continue;
                if (builder.length() > 0) builder.append('/');
                builder.append(criteria.credits.trim());
            }
            credits = builder.toString();
        }
        if (credits.isEmpty() && detail.creditCap != null) {
            credits = detail.creditCap.trim();
        }
        if (!credits.isEmpty()) item.credits = credits;
        refreshItemTexts(item);
    }

    private void mergeDetail(ActivityItem item, JSONObject cached) {
        if (item.activityStart <= 0) item.activityStart = cached.optLong("as", 0);
        if (item.activityEnd <= 0) item.activityEnd = cached.optLong("ae", 0);
        if (item.signStart <= 0) {
            item.signStart = cached.optLong("ss", 0);
            item.signEnd = cached.optLong("se", 0);
        }
        if (item.signOutStart <= 0) {
            item.signOutStart = cached.optLong("os", 0);
            item.signOutEnd = cached.optLong("oe", 0);
        }
        if ((item.place == null || item.place.isEmpty())) {
            String place = cached.optString("p", "");
            if (!place.isEmpty()) item.place = place;
        }
        if ((item.credits == null || item.credits.isEmpty())) {
            String credits = cached.optString("c", "");
            if (!credits.isEmpty()) item.credits = credits;
        }
        refreshItemTexts(item);
    }

    private void refreshItemTexts(ActivityItem item) {
        SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        item.signupText = formatRange(item.registerStart, item.registerEnd, sdf);
        item.activityText = formatRange(item.activityStart, item.activityEnd, sdf);
        item.signText = formatRange(item.signStart, item.signEnd, sdf);
        if (item.signText.isEmpty()) {
            item.signText = formatRange(item.signOutStart, item.signOutEnd, sdf);
        }
        item.placeText = item.place;
        item.limitText = buildLimitText(item);
    }

    private JSONObject loadDetailCache() {
        try {
            String raw = prefs.getDetailCache();
            if (raw == null || raw.isEmpty()) return new JSONObject();
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void saveDetailCache(JSONObject cache) {
        try {
            // 控制缓存体积，最多保留最近 200 条
            if (cache.length() > 200) {
                List<String> keys = new ArrayList<>();
                java.util.Iterator<String> it = cache.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    keys.add(key);
                    if (keys.size() > 200) {
                        it.remove();
                        keys.remove(0);
                    }
                }
            }
            prefs.setDetailCache(cache.toString());
        } catch (Exception ignored) {
        }
    }

    private void putDetailCache(JSONObject cache, ActivityItem item, long time) {
        try {
            JSONObject value = new JSONObject();
            value.put("as", item.activityStart);
            value.put("ae", item.activityEnd);
            value.put("ss", item.signStart);
            value.put("se", item.signEnd);
            value.put("os", item.signOutStart);
            value.put("oe", item.signOutEnd);
            value.put("c", item.credits == null ? "" : item.credits);
            value.put("p", item.place == null ? "" : item.place);
            value.put("t", time);
            cache.put(item.id, value);
        } catch (Exception ignored) {
        }
    }

    private Set<String> parseKnownIds(String s) {
        Set<String> set = new HashSet<>();
        if (s == null || s.isEmpty()) return set;
        for (String p : s.split(",")) if (!p.isEmpty()) set.add(p);
        return set;
    }

    private Map<String, String> parseKnownStatuses(String s) {
        Map<String, String> map = new HashMap<>();
        if (s == null || s.isEmpty()) return map;
        try {
            JSONObject object = new JSONObject(s);
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                map.put(key, object.optString(key, ""));
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    private String statusesToJson(Map<String, String> statuses) {
        JSONObject object = new JSONObject();
        try {
            for (Map.Entry<String, String> entry : statuses.entrySet()) {
                object.put(entry.getKey(), entry.getValue());
            }
        } catch (Exception ignored) {
        }
        return object.toString();
    }
}
