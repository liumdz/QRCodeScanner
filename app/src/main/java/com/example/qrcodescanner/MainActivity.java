package com.example.qrcodescanner;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Patterns;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends AppCompatActivity {

    private TextView tvMode;
    private TextView tvResultType;
    private TextView tvResultContent;
    private TextView tvHistory;

    private Button btnToggleMode;
    private Button btnScan;
    private Button btnPickImage;
    private Button btnOpenUrl;
    private Button btnCopy;
    private Button btnGenerateQr;
    private Button btnSaveCode;
    private Button btnClearHistory;

    private EditText etQrInput;
    private ImageView ivGeneratedQr;
    private Spinner spinnerGenerateFormat;

    private String lastResult = "";
    private String lastSafeUrl = "";

    private boolean scanAllFormats = false;

    private Bitmap currentGeneratedBitmap = null;
    private String currentGeneratedFormatName = "QR_CODE";

    private final List<String> historyList = new ArrayList<>();

    private static final String PREF_NAME = "qr_scan_pref";
    private static final String KEY_HISTORY = "scan_history";
    private static final int MAX_HISTORY_COUNT = 30;

    private final String[] generateFormatNames = {
            "QR_CODE",
            "CODE_128",
            "CODE_39",
            "EAN_13",
            "EAN_8",
            "ITF",
            "DATA_MATRIX",
            "PDF_417"
    };

    private final ActivityResultLauncher<ScanOptions> cameraScanLauncher =
            registerForActivityResult(new ScanContract(), result -> {

                if (result.getContents() == null) {
                    Toast.makeText(this, "已取消扫描", Toast.LENGTH_SHORT).show();
                    return;
                }

                String content = result.getContents().trim();

                if (content.isEmpty()) {
                    Toast.makeText(this, "扫描结果为空，请重新扫描", Toast.LENGTH_SHORT).show();
                    return;
                }

                String formatName = result.getFormatName();
                if (formatName == null || formatName.isEmpty()) {
                    formatName = scanAllFormats ? "未知码制" : "QR_CODE";
                }

                handleRecognizedResult(content, formatName, "摄像头");
            });

    private final ActivityResultLauncher<String> imagePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null) {
                    Toast.makeText(this, "未选择图片", Toast.LENGTH_SHORT).show();
                    return;
                }

                decodeImageFromGallery(uri);
            });

    private final ActivityResultLauncher<String> storagePermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (isGranted) {
                    saveBitmapToGalleryInternal();
                } else {
                    Toast.makeText(this, "未授予存储权限，无法保存图片", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        initViews();
        setupGenerateFormatSpinner();
        loadHistory();
        updateHistoryView();
        updateModeView();

        btnToggleMode.setOnClickListener(v -> toggleMode());
        btnScan.setOnClickListener(v -> startCameraScan());
        btnPickImage.setOnClickListener(v -> imagePickerLauncher.launch("image/*"));
        btnCopy.setOnClickListener(v -> copyResult());
        btnGenerateQr.setOnClickListener(v -> generateSelectedCode());
        btnSaveCode.setOnClickListener(v -> saveGeneratedCodeToGallery());
        btnClearHistory.setOnClickListener(v -> confirmClearHistory());

        btnOpenUrl.setOnClickListener(v -> {
            if (!lastSafeUrl.isEmpty()) {
                openUrl(lastSafeUrl);
            } else {
                Toast.makeText(this, "当前结果不是有效网址", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void initViews() {
        tvMode = findViewById(R.id.tvMode);
        tvResultType = findViewById(R.id.tvResultType);
        tvResultContent = findViewById(R.id.tvResultContent);
        tvHistory = findViewById(R.id.tvHistory);

        btnToggleMode = findViewById(R.id.btnToggleMode);
        btnScan = findViewById(R.id.btnScan);
        btnPickImage = findViewById(R.id.btnPickImage);
        btnOpenUrl = findViewById(R.id.btnOpenUrl);
        btnCopy = findViewById(R.id.btnCopy);
        btnGenerateQr = findViewById(R.id.btnGenerateQr);
        btnSaveCode = findViewById(R.id.btnSaveCode);
        btnClearHistory = findViewById(R.id.btnClearHistory);

        etQrInput = findViewById(R.id.etQrInput);
        ivGeneratedQr = findViewById(R.id.ivGeneratedQr);
        spinnerGenerateFormat = findViewById(R.id.spinnerGenerateFormat);
    }

    private void setupGenerateFormatSpinner() {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                generateFormatNames
        );

        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerGenerateFormat.setAdapter(adapter);
    }

    private void toggleMode() {
        scanAllFormats = !scanAllFormats;
        updateModeView();

        Toast.makeText(
                this,
                scanAllFormats ? "已切换为全部码制识别" : "已切换为仅二维码识别",
                Toast.LENGTH_SHORT
        ).show();
    }

    private void updateModeView() {
        if (scanAllFormats) {
            tvMode.setText("当前模式：二维码 + 条形码 + 其他码制");
            btnToggleMode.setText("切换为仅二维码识别");
        } else {
            tvMode.setText("当前模式：仅二维码");
            btnToggleMode.setText("切换为全部码制识别");
        }
    }

    private void startCameraScan() {
        ScanOptions options = new ScanOptions();

        if (!scanAllFormats) {
            options.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
            options.setPrompt("请将二维码放入扫描框内");
        } else {
            options.setDesiredBarcodeFormats(ScanOptions.ALL_CODE_TYPES);
            options.setPrompt("请将二维码或条形码放入扫描框内");
        }

        options.setCaptureActivity(CustomCaptureActivity.class);
        options.setCameraId(0);
        options.setBeepEnabled(true);
        options.setBarcodeImageEnabled(false);
        options.setOrientationLocked(false);
        options.addExtra("CHARACTER_SET", "UTF-8");

        cameraScanLauncher.launch(options);
    }

    private void decodeImageFromGallery(Uri uri) {
        try (InputStream inputStream = getContentResolver().openInputStream(uri)) {
            if (inputStream == null) {
                Toast.makeText(this, "无法读取图片", Toast.LENGTH_SHORT).show();
                return;
            }

            Bitmap bitmap = BitmapFactory.decodeStream(inputStream);

            if (bitmap == null) {
                Toast.makeText(this, "图片解析失败", Toast.LENGTH_SHORT).show();
                return;
            }

            Result result = decodeBitmap(bitmap);

            handleRecognizedResult(
                    result.getText(),
                    result.getBarcodeFormat().name(),
                    "相册图片"
            );

        } catch (Exception e) {
            Toast.makeText(this, "未识别到二维码或条码，请换一张更清晰的图片", Toast.LENGTH_LONG).show();
        }
    }

    private Result decodeBitmap(Bitmap bitmap) throws Exception {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();

        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);

        RGBLuminanceSource source = new RGBLuminanceSource(width, height, pixels);
        BinaryBitmap binaryBitmap = new BinaryBitmap(new HybridBinarizer(source));

        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(DecodeHintType.POSSIBLE_FORMATS, getSupportedFormats());

        MultiFormatReader reader = new MultiFormatReader();
        return reader.decode(binaryBitmap, hints);
    }

    private List<BarcodeFormat> getSupportedFormats() {
        if (!scanAllFormats) {
            return Arrays.asList(BarcodeFormat.QR_CODE);
        }

        return Arrays.asList(
                BarcodeFormat.QR_CODE,
                BarcodeFormat.EAN_13,
                BarcodeFormat.EAN_8,
                BarcodeFormat.UPC_A,
                BarcodeFormat.UPC_E,
                BarcodeFormat.CODE_128,
                BarcodeFormat.CODE_39,
                BarcodeFormat.CODE_93,
                BarcodeFormat.ITF,
                BarcodeFormat.DATA_MATRIX,
                BarcodeFormat.AZTEC,
                BarcodeFormat.PDF_417
        );
    }

    private void handleRecognizedResult(String content, String codeFormat, String source) {
        if (content == null || content.trim().isEmpty()) {
            Toast.makeText(this, "识别结果为空", Toast.LENGTH_SHORT).show();
            return;
        }

        content = content.trim();

        lastResult = content;
        lastSafeUrl = "";

        String contentType = getContentType(content);

        tvResultType.setText("类型：" + contentType + "　码制：" + codeFormat + "　来源：" + source);
        tvResultContent.setText(content);

        addHistory(content, contentType, codeFormat, source);

        if (isSafeWebUrl(content)) {
            lastSafeUrl = normalizeUrl(content);
            btnOpenUrl.setVisibility(View.VISIBLE);
            showOpenUrlDialog(lastSafeUrl);
        } else {
            btnOpenUrl.setVisibility(View.GONE);
            Toast.makeText(this, "识别成功：" + contentType, Toast.LENGTH_SHORT).show();
        }
    }

    private String getContentType(String content) {
        String text = content.trim();

        if (isSafeWebUrl(text)) {
            return "网址";
        }

        if (Patterns.EMAIL_ADDRESS.matcher(text).matches()) {
            return "邮箱";
        }

        if (isPhoneNumber(text)) {
            return "电话";
        }

        if (text.toUpperCase().startsWith("WIFI:")) {
            return "WiFi 信息";
        }

        return "普通文本";
    }

    private boolean isPhoneNumber(String text) {
        String clean = text.replaceAll("[\\s\\-()]", "");
        if (!clean.matches("^\\+?\\d{7,15}$")) {
            return false;
        }
        return Patterns.PHONE.matcher(clean).matches();
    }

    private boolean isSafeWebUrl(String input) {
        if (input == null) {
            return false;
        }

        String text = input.trim();

        if (text.isEmpty()) {
            return false;
        }

        String lower = text.toLowerCase();

        if (lower.startsWith("javascript:")
                || lower.startsWith("file:")
                || lower.startsWith("intent:")
                || lower.startsWith("content:")
                || lower.startsWith("data:")) {
            return false;
        }

        String normalized = normalizeUrl(text);
        Uri uri = Uri.parse(normalized);

        String scheme = uri.getScheme();

        if (scheme == null) {
            return false;
        }

        if (!scheme.equals("http") && !scheme.equals("https")) {
            return false;
        }

        return Patterns.WEB_URL.matcher(normalized).matches();
    }

    private String normalizeUrl(String input) {
        String text = input.trim();
        String lower = text.toLowerCase();

        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return text;
        }

        if (Patterns.WEB_URL.matcher(text).matches()) {
            return "https://" + text;
        }

        return text;
    }

    private void showOpenUrlDialog(String url) {
        new AlertDialog.Builder(this)
                .setTitle("检测到网址")
                .setMessage("是否使用浏览器打开？\n\n" + url)
                .setPositiveButton("打开", (dialog, which) -> openUrl(url))
                .setNegativeButton("取消", null)
                .show();
    }

    private void openUrl(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
            Toast.makeText(this, "正在打开浏览器", Toast.LENGTH_SHORT).show();
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "未找到可用浏览器", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "打开网址失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void copyResult() {
        if (lastResult == null || lastResult.isEmpty()) {
            Toast.makeText(this, "当前没有可复制的结果", Toast.LENGTH_SHORT).show();
            return;
        }

        ClipboardManager clipboardManager =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);

        ClipData clipData = ClipData.newPlainText("Scan Result", lastResult);
        clipboardManager.setPrimaryClip(clipData);

        Toast.makeText(this, "结果已复制", Toast.LENGTH_SHORT).show();
    }

    private void generateSelectedCode() {
        String text = etQrInput.getText().toString().trim();

        if (text.isEmpty()) {
            Toast.makeText(this, "请输入要生成的内容", Toast.LENGTH_SHORT).show();
            return;
        }

        BarcodeFormat format = getSelectedGenerateFormat();

        if (!validateGenerateInput(text, format)) {
            return;
        }

        try {
            int width = getGenerateWidth(format);
            int height = getGenerateHeight(format);

            HashMap<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.MARGIN, 1);

            if (format == BarcodeFormat.QR_CODE) {
                hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
                hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.H);
            }

            if (format == BarcodeFormat.DATA_MATRIX || format == BarcodeFormat.PDF_417) {
                hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            }

            MultiFormatWriter writer = new MultiFormatWriter();
            BitMatrix bitMatrix = writer.encode(text, format, width, height, hints);

            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);

            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    bitmap.setPixel(x, y, bitMatrix.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }

            currentGeneratedBitmap = bitmap;
            currentGeneratedFormatName = format.name();

            ivGeneratedQr.setImageBitmap(bitmap);
            ivGeneratedQr.setVisibility(View.VISIBLE);
            btnSaveCode.setVisibility(View.VISIBLE);

            Toast.makeText(this, format.name() + " 生成成功", Toast.LENGTH_SHORT).show();

        } catch (Exception e) {
            Toast.makeText(this, "生成失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private BarcodeFormat getSelectedGenerateFormat() {
        Object selectedItem = spinnerGenerateFormat.getSelectedItem();

        if (selectedItem == null) {
            return BarcodeFormat.QR_CODE;
        }

        String selected = selectedItem.toString();

        switch (selected) {
            case "CODE_128":
                return BarcodeFormat.CODE_128;
            case "CODE_39":
                return BarcodeFormat.CODE_39;
            case "EAN_13":
                return BarcodeFormat.EAN_13;
            case "EAN_8":
                return BarcodeFormat.EAN_8;
            case "ITF":
                return BarcodeFormat.ITF;
            case "DATA_MATRIX":
                return BarcodeFormat.DATA_MATRIX;
            case "PDF_417":
                return BarcodeFormat.PDF_417;
            case "QR_CODE":
            default:
                return BarcodeFormat.QR_CODE;
        }
    }

    private boolean validateGenerateInput(String text, BarcodeFormat format) {
        switch (format) {
            case QR_CODE:
            case DATA_MATRIX:
            case PDF_417:
                return true;

            case CODE_128:
                if (text.matches("^[\\x20-\\x7E]+$")) {
                    return true;
                }
                Toast.makeText(this, "CODE_128 建议输入英文、数字或常见符号，不建议输入中文", Toast.LENGTH_LONG).show();
                return false;

            case CODE_39:
                if (text.matches("^[0-9A-Z\\-\\. \\$/\\+%]+$")) {
                    return true;
                }
                Toast.makeText(this, "CODE_39 只支持大写英文、数字和部分符号", Toast.LENGTH_LONG).show();
                return false;

            case EAN_13:
                if (text.matches("^\\d{13}$")) {
                    return true;
                }
                Toast.makeText(this, "EAN_13 需要输入 13 位数字，例如 6901234567892", Toast.LENGTH_LONG).show();
                return false;

            case EAN_8:
                if (text.matches("^\\d{8}$")) {
                    return true;
                }
                Toast.makeText(this, "EAN_8 需要输入 8 位数字，例如 96385074", Toast.LENGTH_LONG).show();
                return false;

            case ITF:
                if (text.matches("^\\d+$") && text.length() % 2 == 0) {
                    return true;
                }
                Toast.makeText(this, "ITF 需要输入偶数位数字，例如 12345678", Toast.LENGTH_LONG).show();
                return false;

            default:
                return true;
        }
    }

    private int getGenerateWidth(BarcodeFormat format) {
        switch (format) {
            case CODE_128:
            case CODE_39:
            case EAN_13:
            case EAN_8:
            case ITF:
                return 1000;
            case PDF_417:
                return 1000;
            default:
                return 800;
        }
    }

    private int getGenerateHeight(BarcodeFormat format) {
        switch (format) {
            case CODE_128:
            case CODE_39:
            case EAN_13:
            case EAN_8:
            case ITF:
                return 320;
            case PDF_417:
                return 420;
            default:
                return 800;
        }
    }

    private void saveGeneratedCodeToGallery() {
        if (currentGeneratedBitmap == null) {
            Toast.makeText(this, "请先生成码图", Toast.LENGTH_SHORT).show();
            return;
        }

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
                return;
            }
        }

        saveBitmapToGalleryInternal();
    }

    private void saveBitmapToGalleryInternal() {
        if (currentGeneratedBitmap == null) {
            Toast.makeText(this, "当前没有可保存的码图", Toast.LENGTH_SHORT).show();
            return;
        }

        String fileName = currentGeneratedFormatName + "_" + System.currentTimeMillis() + ".png";

        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/SmartCodeScanner"
            );
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }

        Uri uri = null;

        try {
            uri = getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    values
            );

            if (uri == null) {
                Toast.makeText(this, "保存失败：无法创建图片文件", Toast.LENGTH_LONG).show();
                return;
            }

            try (OutputStream outputStream = getContentResolver().openOutputStream(uri)) {
                if (outputStream == null) {
                    Toast.makeText(this, "保存失败：无法写入图片", Toast.LENGTH_LONG).show();
                    return;
                }

                boolean success = currentGeneratedBitmap.compress(
                        Bitmap.CompressFormat.PNG,
                        100,
                        outputStream
                );

                if (!success) {
                    Toast.makeText(this, "保存失败：图片压缩失败", Toast.LENGTH_LONG).show();
                    return;
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
            }

            Toast.makeText(this, "已保存到相册：SmartCodeScanner", Toast.LENGTH_LONG).show();

        } catch (Exception e) {
            if (uri != null) {
                getContentResolver().delete(uri, null, null);
            }

            Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void addHistory(String content, String contentType, String codeFormat, String source) {
        String item = "[" + source + " | " + codeFormat + " | " + contentType + "] " + content;

        historyList.remove(item);
        historyList.add(0, item);

        while (historyList.size() > MAX_HISTORY_COUNT) {
            historyList.remove(historyList.size() - 1);
        }

        saveHistory();
        updateHistoryView();
    }

    private void updateHistoryView() {
        if (historyList.isEmpty()) {
            tvHistory.setText("暂无历史记录");
            return;
        }

        StringBuilder builder = new StringBuilder();

        for (int i = 0; i < historyList.size(); i++) {
            builder.append(i + 1)
                    .append(". ")
                    .append(historyList.get(i))
                    .append("\n\n");
        }

        tvHistory.setText(builder.toString().trim());
    }

    private void saveHistory() {
        JSONArray jsonArray = new JSONArray();

        for (String item : historyList) {
            jsonArray.put(item);
        }

        SharedPreferences sharedPreferences =
                getSharedPreferences(PREF_NAME, MODE_PRIVATE);

        sharedPreferences.edit()
                .putString(KEY_HISTORY, jsonArray.toString())
                .apply();
    }

    private void loadHistory() {
        SharedPreferences sharedPreferences =
                getSharedPreferences(PREF_NAME, MODE_PRIVATE);

        String json = sharedPreferences.getString(KEY_HISTORY, "[]");

        historyList.clear();

        try {
            JSONArray jsonArray = new JSONArray(json);

            for (int i = 0; i < jsonArray.length(); i++) {
                historyList.add(jsonArray.getString(i));
            }

        } catch (JSONException e) {
            historyList.clear();
        }
    }

    private void confirmClearHistory() {
        if (historyList.isEmpty()) {
            Toast.makeText(this, "当前没有历史记录", Toast.LENGTH_SHORT).show();
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("清空历史记录")
                .setMessage("确定要清空所有识别历史吗？")
                .setPositiveButton("清空", (dialog, which) -> clearHistory())
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearHistory() {
        historyList.clear();
        saveHistory();
        updateHistoryView();

        lastResult = "";
        lastSafeUrl = "";

        tvResultType.setText("类型：暂无");
        tvResultContent.setText("请点击上方按钮开始扫描或从相册识别");
        btnOpenUrl.setVisibility(View.GONE);

        Toast.makeText(this, "历史记录已清空", Toast.LENGTH_SHORT).show();
    }
}