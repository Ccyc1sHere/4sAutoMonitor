package com.neusoft.activitynotice;

import android.app.Activity;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

/**
 * 原生滑块验证码。只显示验证码图片和滑块，不加载网页。
 */
public class CaptchaBottomSheet extends BottomSheetDialogFragment {
    public interface Listener {
        void onVerified(String captchaVerification);
        void onCancelled();
    }

    private static final String ARG_TENANT = "tenant_id";

    private ImageView ivBackground;
    private ImageView ivJigsaw;
    private SeekBar seekBar;
    private TextView tvStatus;
    private ProgressBar progressBar;
    private FrameLayout imageContainer;
    private TextView btnRefresh;

    private AuthRepository authRepository;
    private AuthRepository.CaptchaChallenge challenge;
    private Listener listener;
    private int jigsawWidth;
    private boolean verifying;
    private boolean verified;

    public static void show(Activity activity, String tenantId, Listener listener) {
        if (!(activity instanceof FragmentActivity)) return;
        CaptchaBottomSheet sheet = new CaptchaBottomSheet();
        Bundle args = new Bundle();
        args.putString(ARG_TENANT, tenantId == null ? "" : tenantId);
        sheet.setArguments(args);
        sheet.listener = listener;
        sheet.show(((FragmentActivity) activity).getSupportFragmentManager(), "captcha");
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setStyle(STYLE_NORMAL, R.style.CaptchaBottomSheetTheme);
        setCancelable(true);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.bottom_sheet_captcha, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        authRepository = new AuthRepository(requireContext());
        ivBackground = view.findViewById(R.id.ivCaptchaBackground);
        ivJigsaw = view.findViewById(R.id.ivCaptchaJigsaw);
        seekBar = view.findViewById(R.id.seekCaptcha);
        tvStatus = view.findViewById(R.id.tvCaptchaStatus);
        progressBar = view.findViewById(R.id.pbCaptcha);
        imageContainer = view.findViewById(R.id.captchaImageContainer);
        btnRefresh = view.findViewById(R.id.btnCaptchaRefresh);

        view.findViewById(R.id.btnCaptchaCancel).setOnClickListener(v -> dismissAllowingStateLoss());
        btnRefresh.setOnClickListener(v -> loadCaptcha());

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateJigsaw(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (verifying || challenge == null) return;
                if (seekBar.getProgress() < 5) {
                    updateJigsaw(0);
                    return;
                }
                verifyCurrent();
            }
        });
        loadCaptcha();
    }

    private void loadCaptcha() {
        if (!isAdded()) return;
        verifying = false;
        verified = false;
        challenge = null;
        seekBar.setEnabled(false);
        seekBar.setProgress(0);
        ivBackground.setImageDrawable(null);
        ivJigsaw.setImageDrawable(null);
        tvStatus.setText("正在获取验证码...");
        progressBar.setVisibility(View.VISIBLE);
        final String tenantId = getTenantId();
        new Thread(() -> {
            final AuthRepository.CaptchaChallenge c = authRepository.fetchCaptcha(tenantId);
            if (!isAdded()) return;
            final Activity activity = getActivity();
            if (activity == null) return;
            activity.runOnUiThread(() -> {
                if (!isAdded() || tvStatus == null || progressBar == null) return;
                progressBar.setVisibility(View.GONE);
                if (c == null || c.error != null || c.background == null || c.jigsaw == null) {
                    challenge = null;
                    seekBar.setEnabled(false);
                    tvStatus.setText(c == null ? "验证码获取失败" : c.error);
                    return;
                }
                challenge = c;
                ivBackground.setImageBitmap(c.background);
                ivJigsaw.setImageBitmap(c.jigsaw);
                seekBar.setEnabled(true);
                seekBar.setProgress(0);
                tvStatus.setText("向右拖动滑块");
                imageContainer.post(() -> scaleJigsaw(c));
            });
        }).start();
    }

    private void scaleJigsaw(AuthRepository.CaptchaChallenge c) {
        int containerWidth = imageContainer.getWidth();
        if (containerWidth <= 0 || c.background == null || c.jigsaw == null) return;
        float scale = containerWidth / (float) c.background.getWidth();
        jigsawWidth = Math.max(1, Math.round(c.jigsaw.getWidth() * scale));
        int jigsawHeight = Math.max(1, Math.round(c.jigsaw.getHeight() * scale));
        ViewGroup.LayoutParams params = ivJigsaw.getLayoutParams();
        params.width = jigsawWidth;
        params.height = jigsawHeight;
        ivJigsaw.setLayoutParams(params);
        ivJigsaw.setTranslationX(0);
    }

    private void updateJigsaw(int progress) {
        if (imageContainer == null || jigsawWidth <= 0) return;
        float fraction = progress / 1000f;
        float maxX = Math.max(0, imageContainer.getWidth() - jigsawWidth);
        ivJigsaw.setTranslationX(fraction * maxX);
    }

    private void verifyCurrent() {
        if (challenge == null || imageContainer.getWidth() <= 0) return;
        verifying = true;
        seekBar.setEnabled(false);
        progressBar.setVisibility(View.VISIBLE);
        tvStatus.setText("正在验证...");
        float fraction = seekBar.getProgress() / 1000f;
        float maxX = Math.max(0, imageContainer.getWidth() - jigsawWidth);
        float translation = fraction * maxX;
        float x = 310f * translation / imageContainer.getWidth();
        final AuthRepository.CaptchaChallenge current = challenge;
        new Thread(() -> {
            final AuthRepository.CaptchaResult result = authRepository.verifyCaptcha(current, x);
            if (!isAdded()) return;
            final Activity activity = getActivity();
            if (activity == null) return;
            activity.runOnUiThread(() -> {
                if (!isAdded() || tvStatus == null || progressBar == null) return;
                progressBar.setVisibility(View.GONE);
                if (result.success) {
                    verified = true;
                    tvStatus.setText("验证成功");
                    if (listener != null) listener.onVerified(result.captchaVerification);
                    dismissAllowingStateLoss();
                } else {
                    verifying = false;
                    seekBar.setEnabled(true);
                    seekBar.setProgress(0);
                    tvStatus.setText(result.message == null ? "验证失败，请重试" : result.message);
                }
            });
        }).start();
    }

    private String getTenantId() {
        String tenant = getArguments() == null ? "" : getArguments().getString(ARG_TENANT, "");
        if (tenant == null || tenant.isEmpty()) {
            tenant = new SessionManager(requireContext()).getTenantId();
        }
        return tenant == null ? "" : tenant;
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        if (!verified && listener != null) {
            listener.onCancelled();
        }
        super.onDismiss(dialog);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        ivBackground = null;
        ivJigsaw = null;
        seekBar = null;
        tvStatus = null;
        progressBar = null;
        imageContainer = null;
        btnRefresh = null;
    }
}
