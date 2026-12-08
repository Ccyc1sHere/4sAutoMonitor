package com.neusoft.activitynotice;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 通知历史存储
 */
public class NotifStore {
    private static final String PREF = "notif_prefs";
    private static final String KEY_LIST = "list";
    private static final int MAX = 50;
    private final SharedPreferences prefs;

    public static class NotifItem {
        public String title;
        public String text;
        public String time;
        public String type;
    }

    public NotifStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public void add(String title, String text, String type) {
        List<NotifItem> list = load();
        NotifItem item = new NotifItem();
        item.title = title;
        item.text = text;
        item.type = type;
        item.time = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date());
        list.add(0, item);
        if (list.size() > MAX) list = list.subList(0, MAX);
        save(list);
    }

    public List<NotifItem> load() {
        List<NotifItem> list = new ArrayList<>();
        String json = prefs.getString(KEY_LIST, "");
        if (json.isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                NotifItem item = new NotifItem();
                item.title = o.optString("title");
                item.text = o.optString("text");
                item.time = o.optString("time");
                item.type = o.optString("type");
                list.add(item);
            }
        } catch (Exception e) { }
        return list;
    }

    private void save(List<NotifItem> list) {
        JSONArray arr = new JSONArray();
        for (NotifItem item : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("title", item.title);
                o.put("text", item.text);
                o.put("time", item.time);
                o.put("type", item.type);
            } catch (Exception e) { }
            arr.put(o);
        }
        prefs.edit().putString(KEY_LIST, arr.toString()).apply();
    }

    public void clear() {
        prefs.edit().remove(KEY_LIST).apply();
    }
}
