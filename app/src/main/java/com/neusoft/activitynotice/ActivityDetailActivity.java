package com.neusoft.activitynotice;

import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.Html;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 原生活动详情页，不加载任何网页。
 */
public class ActivityDetailActivity extends AppCompatActivity {
    public static final String EXTRA_ITEM = "activity_item";

    private ActivityRepository repo;
    private PrefsManager prefs;
    private ActivityRepository.ActivityItem item;
    private ActivityRepository.ActivityDetail detail;
    private List<ActivityRepository.ConfigItem> categories = new ArrayList<>();
    private List<ActivityRepository.ConfigItem> levels = new ArrayList<>();

    private ImageView ivPoster;
    private TextView tvPosterText;
    private TextView tvName;
    private TextView tvBadge;
    private TextView tvStatus;
    private LinearLayout sections;
    private Button btnAction;
    private ProgressBar progressBar;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_activity_detail);
        repo = new ActivityRepository(this);
        prefs = new PrefsManager(this);
        Object extra = getIntent().getSerializableExtra(EXTRA_ITEM);
        if (extra instanceof ActivityRepository.ActivityItem) {
            item = (ActivityRepository.ActivityItem) extra;
        }
        if (item == null) {
            item = new ActivityRepository.ActivityItem();
            item.id = getIntent().getStringExtra("infoId");
        }

        ivPoster = findViewById(R.id.ivDetailPoster);
        tvPosterText = findViewById(R.id.tvDetailPosterText);
        tvName = findViewById(R.id.tvDetailName);
        tvBadge = findViewById(R.id.tvDetailBadge);
        tvStatus = findViewById(R.id.tvDetailStatus);
        sections = findViewById(R.id.detailSections);
        btnAction = findViewById(R.id.btnDetailAction);
        progressBar = findViewById(R.id.pbDetail);

        findViewById(R.id.btnDetailBack).setOnClickListener(v -> finish());
        btnAction.setVisibility(View.GONE);
        loadDetail();
    }

    private void loadDetail() {
        if (item.id == null || item.id.isEmpty()) {
            tvStatus.setText("缺少活动信息");
            return;
        }
        progressBar.setVisibility(View.VISIBLE);
        tvStatus.setText("正在加载...");
        new Thread(() -> {
            final ActivityRepository.ActivityDetail loaded = repo.fetchDetail(item.id);
            final List<ActivityRepository.ConfigItem> categoryList = repo.fetchConfigList("03");
            final List<ActivityRepository.ConfigItem> levelList = repo.fetchConfigList("01");
            runOnUiThread(() -> {
                progressBar.setVisibility(View.GONE);
                if (loaded == null) {
                    tvStatus.setText("活动详情加载失败，请稍后重试");
                    return;
                }
                detail = loaded;
                categories = categoryList;
                levels = levelList;
                renderDetail();
            });
        }).start();
    }

    private void renderDetail() {
        tvStatus.setText("");
        tvName.setText(detail.name);
        tvPosterText.setText(detail.name);
        if (prefs.isImageAutoLoad() && detail.logoPath != null && !detail.logoPath.isEmpty()) {
            tvPosterText.setVisibility(View.GONE);
            ImageLoader.load(ApiClient.imageUrl(detail.logoPath), ivPoster);
        } else {
            tvPosterText.setVisibility(View.VISIBLE);
            ivPoster.setImageDrawable(null);
        }
        updateBadge(item.status);

        sections.removeAllViews();

        LinearLayout basic = addSection("基本信息");
        addRow(basic, "分类：", findName(categories, detail.categoryId));
        addRow(basic, "级别：", findName(levels, detail.levelId));
        addRow(basic, "主办单位：", detail.sponsorName);
        addRow(basic, "承办单位：", detail.undertakeNames);
        addRow(basic, "管理员：", detail.adminName
                + (detail.adminPhone.isEmpty() ? "" : "（" + detail.adminPhone + "）"));
        addRow(basic, "活动地点：", detail.place);
        addRow(basic, "学分上限：", detail.creditCap);

        LinearLayout time = addSection("时间信息");
        addRow(time, "报名时间：", timeRange(detail.registerStart, detail.registerEnd));
        addRow(time, "活动时间：", timeRange(detail.activityStart, detail.activityEnd));
        addRow(time, "签到时间：", timeRange(detail.signInStart, detail.signInEnd));
        addRow(time, "签退时间：", timeRange(detail.signOutStart, detail.signOutEnd));

        if (!detail.introduction.isEmpty()) {
            LinearLayout intro = addSection("活动简介");
            TextView text = new TextView(this);
            text.setTextSize(14);
            text.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
            text.setLineSpacing(dp(4), 1f);
            text.setText(Html.fromHtml(detail.introduction, Html.FROM_HTML_MODE_LEGACY));
            intro.addView(text);
        }

        if (!detail.criteriaList.isEmpty()) {
            LinearLayout evaluation = addSection("评价标准");
            for (ActivityRepository.Criteria c : detail.criteriaList) {
                addRow(evaluation, "获奖等级：", c.rewardName);
                addRow(evaluation, "获得学分：", c.credits);
                if (!c.remark.isEmpty()) addRow(evaluation, "备注：", c.remark);
            }
        }

        LinearLayout registration = addSection("报名信息");
        addRow(registration, "报名方式：", "1".equals(detail.registerWay) ? "个人" : "不限");
        addRow(registration, "是否审核：", "1".equals(detail.ifAudit) ? "需要审核" : "无需审核");
        addRow(registration, "人数限制：", "1".equals(detail.limitPeople)
                ? "限 " + detail.peopleNum + " 人" : "不限");
        if ("1".equals(detail.attendDept) && !detail.deptNames.isEmpty()) {
            addRow(registration, "参与部门：", detail.deptNames);
        }
        if ("1".equals(detail.attendYear) && !detail.yearNames.isEmpty()) {
            addRow(registration, "参与年级：", detail.yearNames);
        }

        if (!detail.itemList.isEmpty()) {
            LinearLayout items = addSection("活动内容");
            for (String value : detail.itemList) {
                addRow(items, "", value);
            }
        }

        if (!detail.fileList.isEmpty()) {
            LinearLayout files = addSection("附件");
            for (ActivityRepository.FileInfo file : detail.fileList) {
                TextView tv = new TextView(this);
                tv.setText(file.fileName);
                tv.setTextColor(ContextCompat.getColor(this, R.color.primary));
                tv.setTextSize(14);
                tv.setPadding(0, dp(6), 0, dp(6));
                tv.setOnClickListener(v -> openUrl(ApiClient.fileUrl(file.fileId)));
                files.addView(tv);
            }
        }

        updateAction();
    }

    private void updateAction() {
        if (detail == null) return;
        btnAction.setVisibility(View.VISIBLE);
        String status = item.status == null ? "" : item.status;
        boolean full = item.full;
        if (("4".equals(status) || "3".equals(status)) && item.registerFlag && !full) {
            setAction("报名", true, v -> doRegister());
        } else if ("4".equals(status) && full) {
            setAction("已满额", false, null);
        } else if ("4".equals(status) && !item.registerFlag) {
            setAction("未到时间", false, null);
        } else if ("0".equals(status)) {
            setAction("查看审核进度", true, v -> showRegisterDetail(1));
        } else if ("1".equals(status)) {
            if (item.cancelRegisterFlag) {
                setAction("取消报名", true, v -> confirmCancel());
            } else {
                setAction("已报名", false, null);
            }
        } else if ("2".equals(status)) {
            setAction("查看驳回原因", true, v -> showRegisterDetail(2));
        } else {
            setAction("活动详情", false, null);
        }
    }

    private void setAction(String text, boolean enabled, View.OnClickListener listener) {
        btnAction.setText(text);
        btnAction.setEnabled(enabled && !busy);
        btnAction.setAlpha(enabled ? 1f : 0.5f);
        btnAction.setOnClickListener(listener);
    }

    private void doRegister() {
        if (busy) return;
        busy = true;
        btnAction.setEnabled(false);
        btnAction.setText("报名中...");
        new Thread(() -> {
            final ActivityRepository.ApiResult result = repo.register(item.id);
            runOnUiThread(() -> {
                busy = false;
                if (result.success) {
                    item.status = "1".equals(detail == null ? "0" : detail.ifAudit) ? "0" : "1";
                    item.registerFlag = false;
                    Toast.makeText(this, "报名成功", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    updateBadge(item.status);
                    updateAction();
                } else {
                    Toast.makeText(this,
                            result.message == null ? "报名失败" : result.message,
                            Toast.LENGTH_LONG).show();
                    updateAction();
                }
            });
        }).start();
    }

    private void confirmCancel() {
        new AlertDialog.Builder(this)
                .setTitle("取消报名")
                .setMessage("确定取消该活动报名吗？")
                .setPositiveButton("确定", (d, w) -> doCancel())
                .setNegativeButton("取消", null)
                .show();
    }

    private void doCancel() {
        if (busy) return;
        if (item.registerId == null || item.registerId.isEmpty()) {
            Toast.makeText(this, "报名记录尚未同步，请返回列表刷新后重试", Toast.LENGTH_LONG).show();
            return;
        }
        busy = true;
        btnAction.setEnabled(false);
        btnAction.setText("取消中...");
        new Thread(() -> {
            final ActivityRepository.ApiResult result = repo.cancelRegister(item.registerId);
            runOnUiThread(() -> {
                busy = false;
                if (result.success) {
                    item.status = "3";
                    Toast.makeText(this, "已取消报名", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    updateBadge(item.status);
                    updateAction();
                } else {
                    Toast.makeText(this,
                            result.message == null ? "取消失败" : result.message,
                            Toast.LENGTH_LONG).show();
                    updateAction();
                }
            });
        }).start();
    }

    private void showRegisterDetail(int flag) {
        if (item.registerId == null || item.registerId.isEmpty()) {
            Toast.makeText(this, "报名记录尚未同步，请返回列表刷新后重试", Toast.LENGTH_LONG).show();
            return;
        }
        new Thread(() -> {
            final ActivityRepository.RegisterDetail detail = repo.fetchRegisterDetail(item.registerId, flag);
            runOnUiThread(() -> {
                if (detail == null) {
                    Toast.makeText(this, "暂时无法获取报名信息", Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder message = new StringBuilder();
                if (!detail.activityName.isEmpty()) message.append("活动：").append(detail.activityName).append("\n");
                if (flag == 1) {
                    message.append("待审人：").append(detail.createBy.isEmpty() ? "—" : detail.createBy).append("\n");
                    message.append("提交时间：").append(time(detail.registerTime));
                } else {
                    message.append("驳回原因：").append(detail.checkInfo.isEmpty() ? "—" : detail.checkInfo).append("\n");
                    message.append("审核人：").append(detail.createBy.isEmpty() ? "—" : detail.createBy).append("\n");
                    message.append("审核时间：").append(time(detail.registerTime));
                }
                new AlertDialog.Builder(this)
                        .setTitle(flag == 1 ? "审核进度" : "驳回原因")
                        .setMessage(message.toString())
                        .setPositiveButton("知道了", null)
                        .show();
            });
        }).start();
    }

    private void updateBadge(String status) {
        String badgeText;
        int color;
        if ("4".equals(status)) { badgeText = "未报名"; color = Color.parseColor("#E6A817"); }
        else if ("0".equals(status)) { badgeText = "审核中"; color = Color.parseColor("#4A90E2"); }
        else if ("1".equals(status)) { badgeText = "已报名"; color = Color.parseColor("#1AB388"); }
        else if ("2".equals(status)) { badgeText = "报名失败"; color = Color.parseColor("#F56C6C"); }
        else if ("3".equals(status)) { badgeText = "取消报名"; color = Color.parseColor("#909399"); }
        else { badgeText = "活动"; color = Color.parseColor("#909399"); }
        tvBadge.setText(badgeText);
        tvBadge.setBackgroundColor(color);
    }

    private LinearLayout addSection(String title) {
        TextView header = new TextView(this);
        header.setText(title);
        header.setTextSize(15);
        header.setTextColor(ContextCompat.getColor(this, R.color.primary));
        header.setTypeface(null, android.graphics.Typeface.BOLD);
        header.setPadding(0, dp(16), 0, dp(8));
        sections.addView(header);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(ContextCompat.getColor(this, R.color.white));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        sections.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private void addRow(LinearLayout parent, String label, String value) {
        TextView tv = new TextView(this);
        tv.setTextSize(14);
        tv.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        tv.setLineSpacing(dp(3), 1f);
        String text = value == null || value.isEmpty() ? "—" : value;
        tv.setText(label + text);
        tv.setPadding(0, dp(5), 0, dp(5));
        parent.addView(tv);
    }

    private String findName(List<ActivityRepository.ConfigItem> list, String id) {
        if (id == null || id.isEmpty()) return "—";
        for (ActivityRepository.ConfigItem item : list) {
            if (id.equals(item.id)) return item.name;
        }
        return id;
    }

    private String timeRange(long start, long end) {
        if (start <= 0 && end <= 0) return "—";
        return time(start) + " 至 " + time(end);
    }

    private String time(long value) {
        if (value <= 0) return "—";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(value));
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
