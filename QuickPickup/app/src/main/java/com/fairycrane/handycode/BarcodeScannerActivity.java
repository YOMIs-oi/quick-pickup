package com.fairycrane.handycode;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight zero-dependency Camera2 barcode scanner for courier shipping labels.
 * Decodes Code 128 (A/B/C) & Code 39 directly on YUV_420_888 luminance frames.
 */
public final class BarcodeScannerActivity extends Activity {
    public static final String EXTRA_SCANNED_WAYBILL = "scanned_waybill";
    private static final int REQUEST_CAMERA = 5201;

    private TextureView previewView;
    private ViewfinderOverlay overlayView;
    private TextView statusLabel;
    private TextView torchButton;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private CaptureRequest.Builder previewRequestBuilder;
    private ImageReader imageReader;
    private Surface previewSurface;
    private Size previewSize = new Size(1280, 720);
    private String cameraId;
    private boolean hasFlash;
    private boolean torchOn;
    private boolean delivered;
    private boolean permissionRequested;
    private final AtomicBoolean decoding = new AtomicBoolean(false);
    private byte[] yScratch;
    private String lastCandidate = "";
    private long lastCandidateAt;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        previewView = new TextureView(this);
        root.addView(previewView, new FrameLayout.LayoutParams(-1, -1));

        overlayView = new ViewfinderOverlay(this);
        root.addView(overlayView, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(42), dp(16), dp(12));

        TextView backBtn = UiStyle.label(this, "‹ 返回", 14, Color.WHITE, true);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        backBtn.setBackground(UiStyle.ripplePill(this, 0x66000000, 0x55ffffff, 18, true));
        backBtn.setOnClickListener(v -> finish());
        topBar.addView(backBtn);

        TextView title = UiStyle.label(this, "扫描快递条形码", 16, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        topBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        torchButton = UiStyle.label(this, "手电筒", 13, Color.WHITE, true);
        torchButton.setGravity(Gravity.CENTER);
        torchButton.setPadding(dp(12), dp(8), dp(12), dp(8));
        torchButton.setBackground(UiStyle.ripplePill(this, 0x66000000, 0x55ffffff, 18, true));
        torchButton.setVisibility(View.INVISIBLE);
        torchButton.setOnClickListener(v -> toggleTorch());
        topBar.addView(torchButton);
        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2));

        statusLabel = UiStyle.label(this, "将快递面单上的条形码对准取景框", 13, Color.WHITE, false);
        statusLabel.setGravity(Gravity.CENTER);
        statusLabel.setPadding(dp(18), dp(10), dp(18), dp(10));
        statusLabel.setBackground(UiStyle.background(this, 0x88000000, 18));
        FrameLayout.LayoutParams tipLp = new FrameLayout.LayoutParams(-2, -2);
        tipLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        tipLp.bottomMargin = dp(64);
        root.addView(statusLabel, tipLp);

        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        if (delivered) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!permissionRequested) {
                permissionRequested = true;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA);
            }
            return;
        }
        startCameraFlow();
    }

    @Override protected void onPause() {
        closeCamera();
        stopCameraThread();
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_CAMERA) return;
        if (grantResults != null && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCameraFlow();
        } else {
            Toast.makeText(this, "需要相机权限才能扫描快递条形码", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void startCameraFlow() {
        startCameraThread();
        if (previewView.isAvailable()) {
            openCamera(previewView.getWidth(), previewView.getHeight());
        } else {
            previewView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                    openCamera(width, height);
                }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                    configurePreviewTransform(width, height);
                }
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                    return true;
                }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
            });
        }
    }

    private void startCameraThread() {
        if (cameraThread != null) return;
        cameraThread = new HandlerThread("quickpickup-camera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    private void stopCameraThread() {
        if (cameraThread == null) return;
        cameraThread.quitSafely();
        try {
            cameraThread.join(500L);
        } catch (InterruptedException ignored) {}
        cameraThread = null;
        cameraHandler = null;
    }

    private void openCamera(int viewWidth, int viewHeight) {
        if (cameraDevice != null || delivered) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            if (manager == null) {
                Toast.makeText(this, "当前设备不支持相机", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            String chosenId = null;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics cc = manager.getCameraCharacteristics(id);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    chosenId = id;
                    break;
                }
            }
            if (chosenId == null && manager.getCameraIdList().length > 0) {
                chosenId = manager.getCameraIdList()[0];
            }
            if (chosenId == null) {
                Toast.makeText(this, "未检测到可用摄像头", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            cameraId = chosenId;
            CameraCharacteristics cc = manager.getCameraCharacteristics(cameraId);
            Boolean flashAvail = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            hasFlash = flashAvail != null && flashAvail;
            mainHandler.post(() -> torchButton.setVisibility(hasFlash ? View.VISIBLE : View.INVISIBLE));

            StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                previewSize = chooseOptimalSize(yuvSizes);
            }
            configurePreviewTransform(viewWidth, viewHeight);

            imageReader = ImageReader.newInstance(previewSize.getWidth(), previewSize.getHeight(),
                ImageFormat.YUV_420_888, 2);
            imageReader.setOnImageAvailableListener(this::onFrameAvailable, cameraHandler);

            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    cameraDevice = camera;
                    createPreviewSession();
                }
                @Override public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    cameraDevice = null;
                }
                @Override public void onError(CameraDevice camera, int error) {
                    camera.close();
                    cameraDevice = null;
                    mainHandler.post(() -> {
                        if (!isFinishing()) {
                            Toast.makeText(BarcodeScannerActivity.this, "相机启动失败，请重试", Toast.LENGTH_SHORT).show();
                            finish();
                        }
                    });
                }
            }, cameraHandler);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开相机：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private static Size chooseOptimalSize(Size[] choices) {
        if (choices == null || choices.length == 0) return new Size(1280, 720);
        Size best = choices[0];
        int bestScore = Integer.MAX_VALUE;
        for (Size s : choices) {
            int w = s.getWidth(), h = s.getHeight();
            if (w < 640 || h < 480 || w > 1920 || h > 1440) continue;
            int score = Math.abs(w - 1280) + Math.abs(h - 720);
            if (score < bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }

    private void configurePreviewTransform(int viewWidth, int viewHeight) {
        if (previewView == null || viewWidth <= 0 || viewHeight <= 0) return;
        // Portrait phone: camera sensor is typically landscape (w > h), rotated 90 deg to portrait.
        float bufW = previewSize.getHeight();
        float bufH = previewSize.getWidth();
        float scale = Math.max(viewWidth / bufW, viewHeight / bufH);
        float scaledW = bufW * scale;
        float scaledH = bufH * scale;
        Matrix matrix = new Matrix();
        matrix.setScale(scaledW / viewWidth, scaledH / viewHeight, viewWidth / 2f, viewHeight / 2f);
        mainHandler.post(() -> previewView.setTransform(matrix));
    }

    private void createPreviewSession() {
        if (cameraDevice == null || imageReader == null || !previewView.isAvailable()) return;
        try {
            SurfaceTexture texture = previewView.getSurfaceTexture();
            if (texture == null) return;
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            if (previewSurface != null) {
                try { previewSurface.release(); } catch (Exception ignored) {}
            }
            previewSurface = new Surface(texture);
            Surface readerSurface = imageReader.getSurface();

            previewRequestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewRequestBuilder.addTarget(previewSurface);
            previewRequestBuilder.addTarget(readerSurface);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            previewRequestBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            if (torchOn && hasFlash) {
                previewRequestBuilder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH);
            }

            cameraDevice.createCaptureSession(Arrays.asList(previewSurface, readerSurface),
                new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession session) {
                        if (cameraDevice == null) return;
                        captureSession = session;
                        try {
                            captureSession.setRepeatingRequest(previewRequestBuilder.build(), null, cameraHandler);
                        } catch (Exception ignored) {}
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession session) {
                        mainHandler.post(() -> Toast.makeText(BarcodeScannerActivity.this,
                            "相机预览初始化失败", Toast.LENGTH_SHORT).show());
                    }
                }, cameraHandler);
        } catch (Exception ignored) {}
    }

    private void toggleTorch() {
        if (!hasFlash || captureSession == null || previewRequestBuilder == null) return;
        torchOn = !torchOn;
        try {
            previewRequestBuilder.set(CaptureRequest.FLASH_MODE,
                torchOn ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            captureSession.setRepeatingRequest(previewRequestBuilder.build(), null, cameraHandler);
            torchButton.setText(torchOn ? "关灯" : "手电筒");
            torchButton.setBackground(UiStyle.ripplePill(this,
                torchOn ? AppTheme.ACCENT : 0x66000000, 0x55ffffff, 18, true));
        } catch (Exception ignored) {}
    }

    private void onFrameAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null || delivered) return;
            if (!decoding.compareAndSet(false, true)) return;

            Image.Plane yPlane = image.getPlanes()[0];
            ByteBuffer buf = yPlane.getBuffer();
            int remaining = buf.remaining();
            if (yScratch == null || yScratch.length < remaining) {
                yScratch = new byte[remaining];
            }
            buf.get(yScratch, 0, remaining);
            int width = image.getWidth();
            int height = image.getHeight();
            int rowStride = yPlane.getRowStride();

            String decoded = BarcodeDecoder.decodeYPlane(yScratch, width, height, rowStride);
            if (!decoded.isEmpty()) {
                String waybill = WaybillResultParser.extractWaybill(decoded);
                if (waybill.isEmpty()) waybill = decoded.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
                if (waybill.matches("[A-Z0-9]{8,32}")) {
                    long now = SystemClock.elapsedRealtime();
                    if (waybill.equals(lastCandidate) && now - lastCandidateAt < 1800L) {
                        delivered = true;
                        final String hit = waybill;
                        mainHandler.post(() -> deliverResult(hit));
                    } else {
                        lastCandidate = waybill;
                        lastCandidateAt = now;
                        final String hint = "已识别：" + waybill + "（确认中…）";
                        mainHandler.post(() -> statusLabel.setText(hint));
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (image != null) {
                try { image.close(); } catch (Exception ignored) {}
            }
            decoding.set(false);
        }
    }

    private void deliverResult(String waybill) {
        Intent out = new Intent();
        out.putExtra(EXTRA_SCANNED_WAYBILL, waybill);
        setResult(RESULT_OK, out);
        finish();
    }

    private void closeCamera() {
        try {
            if (captureSession != null) {
                captureSession.close();
                captureSession = null;
            }
        } catch (Exception ignored) {}
        try {
            if (cameraDevice != null) {
                cameraDevice.close();
                cameraDevice = null;
            }
        } catch (Exception ignored) {}
        try {
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }
        } catch (Exception ignored) {}
        try {
            if (previewSurface != null) {
                previewSurface.release();
                previewSurface = null;
            }
        } catch (Exception ignored) {}
    }

    private int dp(int v) { return UiStyle.dp(this, v); }

    /** Semi-transparent dark mask with bright corner brackets and smooth scanning laser line. */
    private static final class ViewfinderOverlay extends View {
        private final Paint maskPaint = new Paint();
        private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint laserPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private float laserProgress;

        ViewfinderOverlay(Context context) {
            super(context);
            maskPaint.setColor(0x99000000);
            cornerPaint.setColor(AppTheme.ACCENT);
            cornerPaint.setStyle(Paint.Style.STROKE);
            cornerPaint.setStrokeWidth(UiStyle.dp(context, 4));
            cornerPaint.setStrokeCap(Paint.Cap.ROUND);
            laserPaint.setColor(0xddff8e6b);
            laserPaint.setStrokeWidth(UiStyle.dp(context, 2));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float boxW = w * 0.84f;
            float boxH = Math.min(h * 0.28f, boxW * 0.56f);
            float left = (w - boxW) / 2f;
            float top = (h - boxH) / 2f;
            box.set(left, top, left + boxW, top + boxH);

            canvas.drawRect(0, 0, w, box.top, maskPaint);
            canvas.drawRect(0, box.bottom, w, h, maskPaint);
            canvas.drawRect(0, box.top, box.left, box.bottom, maskPaint);
            canvas.drawRect(box.right, box.top, w, box.bottom, maskPaint);

            float c = boxW * 0.08f;
            // Top-left, top-right, bottom-left, bottom-right corners
            canvas.drawLine(box.left, box.top + c, box.left, box.top, cornerPaint);
            canvas.drawLine(box.left, box.top, box.left + c, box.top, cornerPaint);
            canvas.drawLine(box.right - c, box.top, box.right, box.top, cornerPaint);
            canvas.drawLine(box.right, box.top, box.right, box.top + c, cornerPaint);
            canvas.drawLine(box.left, box.bottom - c, box.left, box.bottom, cornerPaint);
            canvas.drawLine(box.left, box.bottom, box.left + c, box.bottom, cornerPaint);
            canvas.drawLine(box.right - c, box.bottom, box.right, box.bottom, cornerPaint);
            canvas.drawLine(box.right, box.bottom, box.right, box.bottom - c, cornerPaint);

            float laserY = box.top + box.height() * (0.12f + 0.76f * laserProgress);
            canvas.drawLine(box.left + c * 0.4f, laserY, box.right - c * 0.4f, laserY, laserPaint);

            laserProgress += 0.018f;
            if (laserProgress > 1f) laserProgress = 0f;
            if (isAttachedToWindow() && getWindowVisibility() == View.VISIBLE) {
                postInvalidateDelayed(24L);
            }
        }
    }
}
