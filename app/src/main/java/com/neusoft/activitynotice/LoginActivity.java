package com.neusoft.activitynotice;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

/**
 * 原生登录页。账号密码只在这里输入一次，之后由凭据存储自动恢复。
 */
public class LoginActivity extends AppCompatActivity {
    private static final String DEFAULT_SCHOOL = "成都东软学院";
    /** 强制显示登录表单：即使本地还有 token，也允许用户手动重新登录 */
    public static final String EXTRA_FORCE_LOGIN = "force_login";

    private EditText etSchool;
    private EditText etUsername;
    private EditText etPassword;
    private Button btnLogin;
    private ProgressBar progressBar;
    private TextView tvStatus;

    private AuthRepository auth;
    private CredentialStore credentials;
    private SessionManager session;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);
        auth = new AuthRepository(this);
        credentials = new CredentialStore(this);
        session = new SessionManager(this);
        boolean forceLogin = getIntent().getBooleanExtra(EXTRA_FORCE_LOGIN, false);
        if (!forceLogin && session.isLoggedIn()
                && !SessionRecoveryManager.get(this).isManualRequired()) {
            openMain();
            return;
        }

        etSchool = findViewById(R.id.etSchool);
        etUsername = findViewById(R.id.etUsername);
        etPassword = findViewById(R.id.etPassword);
        btnLogin = findViewById(R.id.btnLogin);
        progressBar = findViewById(R.id.pbLogin);
        tvStatus = findViewById(R.id.tvLoginStatus);

        String school = credentials.getTenantName();
        if (school.isEmpty()) school = session.getTenantName();
        if (school.isEmpty()) school = DEFAULT_SCHOOL;
        etSchool.setText(school);

        String username = credentials.getUsername();
        if (username.isEmpty()) username = session.getUsername();
        etUsername.setText(username);
        etPassword.setText(credentials.getPassword());

        btnLogin.setOnClickListener(v -> startLogin());
    }

    private void startLogin() {
        final String school = etSchool.getText().toString().trim();
        final String username = etUsername.getText().toString().trim();
        final String password = etPassword.getText().toString();
        if (school.isEmpty() || username.isEmpty() || password.isEmpty()) {
            tvStatus.setText("请填写学校、账号和密码");
            return;
        }
        setBusy(true, "正在准备验证码...");
        new Thread(() -> {
            String tenantId = credentials.getTenantId();
            if (tenantId.isEmpty()) tenantId = session.getTenantId();
            if (tenantId.isEmpty()) tenantId = auth.resolveTenantId(school);
            if (tenantId.isEmpty()) {
                showError("无法识别学校，请检查学校名称");
                return;
            }
            final String finalTenantId = tenantId;
            AuthRepository.CaptchaChallenge challenge = auth.fetchCaptcha(tenantId);
            runOnUiThread(() -> {
                setBusy(false, "");
                if (challenge.error != null || challenge.background == null || challenge.jigsaw == null) {
                    tvStatus.setText(challenge.error == null ? "验证码获取失败" : challenge.error);
                    return;
                }
                CaptchaBottomSheet.show(this, finalTenantId, new CaptchaBottomSheet.Listener() {
                    @Override
                    public void onVerified(String captchaVerification) {
                        doLogin(school, username, password, finalTenantId, captchaVerification);
                    }

                    @Override
                    public void onCancelled() {
                        tvStatus.setText("已取消验证");
                    }
                });
            });
        }).start();
    }

    private void doLogin(String school, String username, String password,
                         String tenantId, String captchaVerification) {
        setBusy(true, "正在登录...");
        new Thread(() -> {
            AuthRepository.LoginResult result =
                    auth.login(school, username, password, captchaVerification, tenantId);
            runOnUiThread(() -> {
                if (result.success) {
                    credentials.save(username, password, school, tenantId);
                    SessionRecoveryManager.get(LoginActivity.this).onManualLoginSuccess();
                    Toast.makeText(LoginActivity.this, "登录成功", Toast.LENGTH_SHORT).show();
                    openMain();
                } else {
                    setBusy(false, result.message == null ? "登录失败" : result.message);
                }
            });
        }).start();
    }

    private void showError(String message) {
        runOnUiThread(() -> setBusy(false, message));
    }

    private void setBusy(boolean busy, String status) {
        btnLogin.setEnabled(!busy);
        progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (status != null && !status.isEmpty()) tvStatus.setText(status);
    }

    private void openMain() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
