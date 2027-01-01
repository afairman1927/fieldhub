package com.fieldhub.ble;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * Flipper-Zero-style interactive Heltec WiFi LoRa 32 V4.3 R2 hardware board widget.
 *
 * Renders the Heltec V4.3 R2 PCB (915 MHz SMA antenna stub, USB-C port, header pin rails with
 * CANBus J3 Pin 4/6 highlight, live glowing status LED, tactile PRG button, and recessed
 * glowing 128x64 turquoise-cyan OLED screen in authentic ProFont).
 *
 * Supports direct swiping left/right across the virtual OLED to switch categories (mirroring
 * right-to-left slide animations in lockstep with the physical Heltec OLED), tapping left/right
 * arrows, tapping PRG/OLED to select, and compact/full height modes.
 */
public class HeltecBoardView extends View {

    public interface OnBoardActionListener {
        void onStep(int dir);
        void onSelect();
        void onBack();
    }

    private OnBoardActionListener listener;

    // Live state mirrored from Heltec OLED + status
    private String headerLeft = "FIELDHUB";
    private String headerRight = "BLE";
    private String itemLabel = "WarDriver";
    private String subLine = "Swipe OLED or tap < OK >";
    private String pageStr = "1/9";
    private String iconKey = "wardriver";
    private boolean linked = false;
    private boolean scanning = false;
    private boolean canActive = false;
    private boolean flockActive = false;
    private boolean flockInverted = false;
    private String flockTitle = "!! FLOCK !!";
    private String flockDetail = "";
    private boolean compactMode = false;

    // Right-to-left slide animation matching physical Heltec SSD1306
    private String prevLabel = "";
    private String prevIconKey = "";
    private long slideStartMs = 0L;
    private int slideDir = 1;
    private static final long SLIDE_DURATION_MS = 190L;

    // LED pulse animation ticker
    private boolean ledPhase = false;
    private final Runnable ledPulse = new Runnable() {
        @Override
        public void run() {
            if (flockActive || scanning) {
                ledPhase = !ledPhase;
                invalidate();
                postDelayed(this, flockActive ? 110L : 520L);
            }
        }
    };

    // Touch gesture tracking
    private float downX = 0f;
    private float downY = 0f;
    private final RectF oledRect = new RectF();
    private final RectF prgBtnRect = new RectF();
    private final RectF backBtnRect = new RectF();

    // Reusable paints (zero allocation during onDraw)
    private final Paint pPcb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTrace = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pMetal = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pOledBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pOledBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pScanline = new Paint();
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTextMuted = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTextTitle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBtnFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();

    private float d;
    private Typeface profont;

    public HeltecBoardView(Context context) {
        super(context);
        init(context);
    }

    public HeltecBoardView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public HeltecBoardView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context ctx) {
        d = ctx.getResources().getDisplayMetrics().density;
        profont = OledFonts.profont(ctx);

        pPcb.setStyle(Paint.Style.FILL);
        pPcb.setColor(ContextCompat.getColor(ctx, R.color.fh_pcb_dark));

        pTrace.setStyle(Paint.Style.STROKE);
        pTrace.setStrokeWidth(1.1f * d);
        pTrace.setColor(ContextCompat.getColor(ctx, R.color.fh_pcb_trace));

        pGold.setStyle(Paint.Style.FILL);
        pGold.setColor(ContextCompat.getColor(ctx, R.color.fh_pcb_gold));

        pMetal.setStyle(Paint.Style.FILL);
        pMetal.setColor(Color.parseColor("#3B5560"));

        pOledBg.setStyle(Paint.Style.FILL);
        pOledBg.setColor(ContextCompat.getColor(ctx, R.color.fh_terminal_bg));

        pOledBorder.setStyle(Paint.Style.STROKE);
        pOledBorder.setStrokeWidth(1.5f * d);
        pOledBorder.setColor(ContextCompat.getColor(ctx, R.color.fh_primary));

        pScanline.setColor(Color.argb(26, 0, 229, 255));
        pScanline.setStrokeWidth(1f);

        pText.setTypeface(profont);
        pText.setColor(ContextCompat.getColor(ctx, R.color.fh_primary));
        pText.setTextSize(10.5f * d);

        pTextMuted.setTypeface(profont);
        pTextMuted.setColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        pTextMuted.setTextSize(9.5f * d);

        pTextTitle.setTypeface(Typeface.create(profont, Typeface.BOLD));
        pTextTitle.setColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        pTextTitle.setTextSize(15f * d);

        pBtnFill.setStyle(Paint.Style.FILL);
        pBtnFill.setColor(ContextCompat.getColor(ctx, R.color.fh_surface_alt));
    }

    public void setOnBoardActionListener(OnBoardActionListener listener) {
        this.listener = listener;
    }

    public void setCompactMode(boolean compact) {
        if (this.compactMode != compact) {
            this.compactMode = compact;
            requestLayout();
            invalidate();
        }
    }

    public boolean isCompactMode() {
        return compactMode;
    }

    public void updateOledState(FieldhubModels.UiSyncState ui, boolean isLinked, int batPct,
                                boolean isScanning, boolean isCanActive) {
        String newLabel = (ui != null && ui.item != null && !ui.item.isEmpty()) ? ui.item : "WarDriver";
        if ("CAN Bus".equals(newLabel)) newLabel = "CANBus";
        String newIcon = (ui != null && ui.icon != null && !ui.icon.isEmpty()) ? ui.icon : "wardriver";

        if (!newLabel.equals(this.itemLabel) && !this.itemLabel.isEmpty()) {
            this.prevLabel = this.itemLabel;
            this.prevIconKey = this.iconKey;
            this.slideDir = 1;
            this.slideStartMs = System.currentTimeMillis();
        }

        this.itemLabel = newLabel;
        this.iconKey = newIcon;
        if (ui != null) {
            String catLbl = "CAN Bus".equals(ui.catLabel) ? "CANBus" : ui.catLabel;
            this.headerLeft = ui.inSub ? ("> " + catLbl) : "FIELDHUB";
            this.subLine = (ui.toast != null && !ui.toast.isEmpty()) ? ui.toast : ui.subLine;
            this.pageStr = ui.inSub
                    ? ((ui.sub + 1) + "/" + Math.max(1, ui.subCount))
                    : ((ui.cat + 1) + "/" + Math.max(1, ui.catCount));
        }
        this.linked = isLinked;
        this.canActive = isCanActive;
        this.headerRight = (isLinked ? "* " : "") + (batPct >= 0 ? (batPct + "%") : "V4.3");

        boolean wasAnim = this.scanning || this.flockActive;
        this.scanning = isScanning;
        if ((this.scanning || this.flockActive) && !wasAnim) {
            removeCallbacks(ledPulse);
            post(ledPulse);
        }
        invalidate();
    }

    public void updateFlockOverlay(boolean active, boolean inverted, String kind, String detail) {
        boolean wasActive = this.flockActive;
        this.flockActive = active;
        this.flockInverted = inverted;
        this.flockTitle = (kind != null && !kind.isEmpty()) ? ("!! " + kind + " !!") : "!! FLOCK !!";
        this.flockDetail = detail != null ? detail : "";
        if (active && !wasActive) {
            removeCallbacks(ledPulse);
            post(ledPulse);
        }
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.round((compactMode ? 68f : 118f) * d);
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        // 1. Heltec V4.3 R2 PCB Outline + SMA Antenna Stub + USB-C Port
        float padX = 14f * d;
        float padY = 4f * d;
        float pcbLeft = padX + 12f * d;   // room for 915 MHz SMA connector on left
        float pcbRight = w - padX - 8f * d; // room for USB-C bezel on right
        float pcbTop = padY;
        float pcbBottom = h - padY;

        // Gold SMA 915 MHz Antenna connector on left edge
        float smaMidY = pcbTop + (pcbBottom - pcbTop) * 0.38f;
        tmpRect.set(padX - 2f * d, smaMidY - 8f * d, pcbLeft + 2f * d, smaMidY + 8f * d);
        canvas.drawRoundRect(tmpRect, 2f * d, 2f * d, pGold);
        // Knurled SMA threads
        pTrace.setColor(Color.parseColor("#8A6518"));
        for (float tx = padX + 1f * d; tx < pcbLeft - 1f * d; tx += 3f * d) {
            canvas.drawLine(tx, smaMidY - 7f * d, tx, smaMidY + 7f * d, pTrace);
        }
        pTrace.setColor(ContextCompat.getColor(getContext(), R.color.fh_pcb_trace));

        // Brushed metal USB-C port on right edge
        float usbMidY = pcbTop + (pcbBottom - pcbTop) * 0.50f;
        tmpRect.set(pcbRight - 2f * d, usbMidY - 10f * d, pcbRight + 7f * d, usbMidY + 10f * d);
        canvas.drawRoundRect(tmpRect, 2.5f * d, 2.5f * d, pMetal);

        // Main Dark PCB Board
        tmpRect.set(pcbLeft, pcbTop, pcbRight, pcbBottom);
        canvas.drawRoundRect(tmpRect, 7f * d, 7f * d, pPcb);
        pOledBorder.setColor(ContextCompat.getColor(getContext(),
                flockActive ? R.color.fh_red : R.color.fh_border));
        pOledBorder.setStrokeWidth(1.2f * d);
        canvas.drawRoundRect(tmpRect, 7f * d, 7f * d, pOledBorder);

        // Subtle PCB traces & silkscreen corner mounting holes
        if (!compactMode) {
            float holeR = 2.6f * d;
            pGold.setColor(ContextCompat.getColor(getContext(), R.color.fh_pcb_gold));
            canvas.drawCircle(pcbLeft + 7f * d, pcbTop + 7f * d, holeR, pGold);
            canvas.drawCircle(pcbRight - 7f * d, pcbTop + 7f * d, holeR, pGold);
            canvas.drawCircle(pcbLeft + 7f * d, pcbBottom - 7f * d, holeR, pGold);
            canvas.drawCircle(pcbRight - 7f * d, pcbBottom - 7f * d, holeR, pGold);

            // Top & bottom gold GPIO pin headers (18 pins each rail; J3 Pin 4 & 6 glow cyan when CANBus active)
            float railStart = pcbLeft + 18f * d;
            float railEnd = pcbRight - 18f * d;
            int pinCount = 16;
            float step = (railEnd - railStart) / (pinCount - 1);
            for (int i = 0; i < pinCount; i++) {
                float px = railStart + i * step;
                boolean canPin = canActive && (i == 3 || i == 5);
                pGold.setColor(canPin
                        ? ContextCompat.getColor(getContext(), R.color.fh_oled_glow)
                        : ContextCompat.getColor(getContext(), R.color.fh_pcb_gold));
                canvas.drawCircle(px, pcbTop + 4.5f * d, 1.5f * d, pGold);
                canvas.drawCircle(px, pcbBottom - 4.5f * d, 1.5f * d, pGold);
            }
            pGold.setColor(ContextCompat.getColor(getContext(), R.color.fh_pcb_gold));
        }

        // Left PCB Silkscreen + Live Status LED (GPIO 35) + Tactile Back button
        float leftColW = compactMode ? 36f * d : 52f * d;
        float rightColW = compactMode ? 44f * d : 56f * d;

        float ledCx = pcbLeft + leftColW * 0.48f;
        float ledCy = pcbTop + (compactMode ? 18f * d : 26f * d);
        if (flockActive) {
            pLed.setColor(ledPhase ? Color.WHITE : ContextCompat.getColor(getContext(), R.color.fh_red));
        } else if (scanning) {
            pLed.setColor(ledPhase
                    ? ContextCompat.getColor(getContext(), R.color.fh_oled_glow)
                    : Color.parseColor("#0A3642"));
        } else if (linked) {
            pLed.setColor(ContextCompat.getColor(getContext(), R.color.fh_green));
        } else {
            pLed.setColor(ContextCompat.getColor(getContext(), R.color.fh_amber));
        }
        // Soft LED halo
        pLed.setAlpha(70);
        canvas.drawCircle(ledCx, ledCy, 7f * d, pLed);
        pLed.setAlpha(255);
        canvas.drawCircle(ledCx, ledCy, 3.2f * d, pLed);

        if (!compactMode) {
            pTextMuted.setTextSize(7.5f * d);
            pTextMuted.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("915MHz", ledCx, ledCy + 14f * d, pTextMuted);
            canvas.drawText("V4.3", ledCx, ledCy + 23f * d, pTextMuted);

            // Tactile BACK ("RST/↩") button on lower-left PCB
            backBtnRect.set(pcbLeft + 8f * d, pcbBottom - 34f * d, pcbLeft + leftColW - 6f * d, pcbBottom - 13f * d);
            canvas.drawRoundRect(backBtnRect, 3f * d, 3f * d, pBtnFill);
            pOledBorder.setColor(ContextCompat.getColor(getContext(), R.color.fh_border));
            pOledBorder.setStrokeWidth(1f * d);
            canvas.drawRoundRect(backBtnRect, 3f * d, 3f * d, pOledBorder);
            pText.setTextSize(9f * d);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setColor(ContextCompat.getColor(getContext(), R.color.fh_amber));
            canvas.drawText("↩", backBtnRect.centerX(), backBtnRect.centerY() + 3.5f * d, pText);
        } else {
            backBtnRect.setEmpty();
        }

        // Tactile PRG ("OK") hardware button on right PCB bezel
        float prgTop = compactMode ? (pcbTop + 10f * d) : (pcbTop + 26f * d);
        float prgBot = compactMode ? (pcbBottom - 10f * d) : (pcbBottom - 26f * d);
        prgBtnRect.set(pcbRight - rightColW + 6f * d, prgTop, pcbRight - 7f * d, prgBot);
        canvas.drawRoundRect(prgBtnRect, 4f * d, 4f * d, pBtnFill);
        pOledBorder.setColor(ContextCompat.getColor(getContext(), R.color.fh_primary));
        pOledBorder.setStrokeWidth(1.2f * d);
        canvas.drawRoundRect(prgBtnRect, 4f * d, 4f * d, pOledBorder);
        pText.setTextSize(compactMode ? 9.5f * d : 10.5f * d);
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setColor(ContextCompat.getColor(getContext(), R.color.fh_oled_glow));
        canvas.drawText("PRG", prgBtnRect.centerX(), prgBtnRect.centerY() - (compactMode ? 0f : 2f * d), pText);
        if (!compactMode) {
            pTextMuted.setTextSize(7.5f * d);
            pTextMuted.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("OK", prgBtnRect.centerX(), prgBtnRect.centerY() + 10f * d, pTextMuted);
        }

        // 2. Center Recessed Glowing 128x64 Turquoise-Cyan SSD1306 OLED Screen
        float oledPadV = compactMode ? 6f * d : 11f * d;
        oledRect.set(pcbLeft + leftColW, pcbTop + oledPadV, pcbRight - rightColW, pcbBottom - oledPadV);

        boolean invertScreen = flockActive && flockInverted;
        pOledBg.setColor(invertScreen
                ? ContextCompat.getColor(getContext(), R.color.fh_red)
                : ContextCompat.getColor(getContext(), R.color.fh_terminal_bg));
        canvas.drawRoundRect(oledRect, 4f * d, 4f * d, pOledBg);

        // Glowing cyan bezel around OLED glass
        pOledBorder.setColor(ContextCompat.getColor(getContext(),
                flockActive ? R.color.fh_red : R.color.fh_primary));
        pOledBorder.setStrokeWidth(1.6f * d);
        canvas.drawRoundRect(oledRect, 4f * d, 4f * d, pOledBorder);

        // Clip inside OLED screen
        canvas.save();
        canvas.clipRect(oledRect.left + 2f * d, oledRect.top + 2f * d,
                oledRect.right - 2f * d, oledRect.bottom - 2f * d);

        // Subtle CRT/OLED horizontal pixel scanlines
        for (float sy = oledRect.top + 3f * d; sy < oledRect.bottom - 2f * d; sy += 3f * d) {
            canvas.drawLine(oledRect.left + 2f * d, sy, oledRect.right - 2f * d, sy, pScanline);
        }

        if (flockActive) {
            drawFlockOled(canvas, invertScreen);
        } else {
            drawLiveCarouselOled(canvas);
        }

        canvas.restore();
    }

    private void drawFlockOled(Canvas canvas, boolean inverted) {
        int fg = inverted ? Color.BLACK : ContextCompat.getColor(getContext(), R.color.fh_red);
        pTextTitle.setColor(fg);
        pTextTitle.setTextSize((compactMode ? 12.5f : 15f) * d);
        pTextTitle.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(flockTitle, oledRect.centerX(),
                oledRect.top + oledRect.height() * (compactMode ? 0.46f : 0.42f), pTextTitle);

        pText.setColor(inverted ? Color.BLACK : ContextCompat.getColor(getContext(), R.color.fh_oled_glow));
        pText.setTextSize((compactMode ? 8.5f : 9.5f) * d);
        pText.setTextAlign(Paint.Align.CENTER);
        String dLine = flockDetail.length() > 30 ? flockDetail.substring(0, 30) : flockDetail;
        canvas.drawText(dLine, oledRect.centerX(),
                oledRect.top + oledRect.height() * (compactMode ? 0.80f : 0.76f), pText);
    }

    private void drawLiveCarouselOled(Canvas canvas) {
        int cyan = ContextCompat.getColor(getContext(), R.color.fh_primary);
        int glow = ContextCompat.getColor(getContext(), R.color.fh_oled_glow);
        int muted = ContextCompat.getColor(getContext(), R.color.fh_text_muted);

        // Top 1-line OLED status bar
        float topBarY = oledRect.top + (compactMode ? 11f * d : 13.5f * d);
        pText.setColor(cyan);
        pText.setTextSize((compactMode ? 8.5f : 9.5f) * d);
        pText.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(headerLeft, oledRect.left + 6f * d, topBarY, pText);

        pText.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(headerRight, oledRect.right - 6f * d, topBarY, pText);

        pTrace.setColor(ContextCompat.getColor(getContext(), R.color.fh_border));
        canvas.drawLine(oledRect.left + 4f * d, topBarY + 3f * d, oledRect.right - 4f * d, topBarY + 3f * d, pTrace);

        // Slide animation progress (matches physical Heltec 180 ms ease-out right-to-left)
        float animShift = 0f;
        boolean animating = false;
        if (slideStartMs > 0L) {
            long elapsed = System.currentTimeMillis() - slideStartMs;
            if (elapsed < SLIDE_DURATION_MS) {
                float t = (float) elapsed / (float) SLIDE_DURATION_MS;
                float ease = 1f - (1f - t) * (1f - t) * (1f - t);
                animShift = oledRect.width() * ease;
                animating = true;
                postInvalidateOnAnimation();
            } else {
                slideStartMs = 0L;
            }
        }

        // Center stage: <  [Icon] Label  >
        float midY = oledRect.top + oledRect.height() * (compactMode ? 0.57f : 0.53f);
        pText.setColor(muted);
        pText.setTextSize(12f * d);
        pText.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("<", oledRect.left + 6f * d, midY + 4f * d, pText);
        pText.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(">", oledRect.right - 6f * d, midY + 4f * d, pText);

        if (animating && !prevLabel.isEmpty()) {
            drawStageCard(canvas, prevIconKey, prevLabel, -slideDir * animShift, midY, glow);
            drawStageCard(canvas, iconKey, itemLabel, slideDir * (oledRect.width() - animShift), midY, glow);
        } else {
            drawStageCard(canvas, iconKey, itemLabel, 0f, midY, glow);
        }

        // Bottom OLED footer strip (subLine + page counter)
        if (!compactMode) {
            float botLineY = oledRect.bottom - 14f * d;
            canvas.drawLine(oledRect.left + 4f * d, botLineY, oledRect.right - 4f * d, botLineY, pTrace);
            pTextMuted.setColor(muted);
            pTextMuted.setTextSize(8.5f * d);
            pTextMuted.setTextAlign(Paint.Align.LEFT);
            String sub = subLine != null ? subLine : "";
            if (sub.length() > 24) sub = sub.substring(0, 24);
            canvas.drawText(sub, oledRect.left + 6f * d, oledRect.bottom - 4f * d, pTextMuted);
            pTextMuted.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(pageStr, oledRect.right - 6f * d, oledRect.bottom - 4f * d, pTextMuted);
        }
    }

    private void drawStageCard(Canvas canvas, String key, String label, float dx, float midY, int color) {
        int iconRes = resolveIconRes(key);
        Drawable dr = ContextCompat.getDrawable(getContext(), iconRes);

        if (!compactMode) {
            // Match physical Heltec SSD1306 OLED layout: crisp icon centered ABOVE the word
            int iconSize = Math.round(22f * d);
            float centerX = oledRect.centerX() + dx;
            float iconTop = midY - 19f * d;

            if (dr != null) {
                Drawable mut = dr.mutate();
                mut.setTint(ContextCompat.getColor(getContext(), R.color.fh_primary));
                int ix = Math.round(centerX - iconSize / 2f);
                int iy = Math.round(iconTop);
                mut.setBounds(ix, iy, ix + iconSize, iy + iconSize);
                mut.draw(canvas);
            }

            pTextTitle.setColor(color);
            pTextTitle.setTextSize(14.5f * d);
            pTextTitle.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(label, centerX, iconTop + iconSize + 15f * d, pTextTitle);
            return;
        }

        int iconSize = Math.round(16f * d);
        pTextTitle.setColor(color);
        pTextTitle.setTextSize(13f * d);
        pTextTitle.setTextAlign(Paint.Align.LEFT);
        float textW = pTextTitle.measureText(label);
        float gap = 6f * d;
        float totalW = iconSize + gap + textW;
        float startX = oledRect.centerX() - totalW / 2f + dx;

        if (dr != null) {
            Drawable mut = dr.mutate();
            mut.setTint(ContextCompat.getColor(getContext(), R.color.fh_primary));
            int ix = Math.round(startX);
            int iy = Math.round(midY - iconSize / 2f);
            mut.setBounds(ix, iy, ix + iconSize, iy + iconSize);
            mut.draw(canvas);
        }

        Paint.FontMetrics fm = pTextTitle.getFontMetrics();
        float baseline = midY - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, startX + iconSize + gap, baseline, pTextTitle);
    }

    private int resolveIconRes(String key) {
        if (key == null) return R.drawable.ic_fh_wardriver;
        switch (key) {
            case "wifi":      return R.drawable.ic_fh_wifi;
            case "bluetooth": return R.drawable.ic_fh_bluetooth;
            case "portal":    return R.drawable.ic_fh_portal;
            case "lora":      return R.drawable.ic_fh_lora;
            case "mac":       return R.drawable.ic_fh_mac;
            case "macro":     return R.drawable.ic_fh_macro;
            case "canbus":    return R.drawable.ic_fh_canbus;
            case "system":    return R.drawable.ic_fh_system;
            case "play":      return R.drawable.ic_fh_play;
            case "stop":      return R.drawable.ic_fh_stop;
            case "radar":     return R.drawable.ic_fh_radar;
            case "shield":    return R.drawable.ic_fh_shield;
            case "announce":  return R.drawable.ic_fh_announce;
            case "back":      return R.drawable.ic_fh_back;
            default:          return R.drawable.ic_fh_wardriver;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (listener == null) return super.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                float upX = event.getX();
                float upY = event.getY();
                float dx = upX - downX;
                float dy = upY - downY;

                // Horizontal swipe across the OLED glass steps categories just like PRG navigation
                if (Math.abs(dx) > 28f * d && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                    slideDir = dx < 0 ? 1 : -1;
                    listener.onStep(slideDir);
                    performClick();
                    return true;
                }

                // Tactile PRG button on right PCB bezel
                if (prgBtnRect.contains(upX, upY)) {
                    listener.onSelect();
                    performClick();
                    return true;
                }

                // Tactile Back button on lower-left PCB bezel
                if (!backBtnRect.isEmpty() && backBtnRect.contains(upX, upY)) {
                    listener.onBack();
                    performClick();
                    return true;
                }

                // Tap inside OLED screen: left 25% = < Prev, right 25% = > Next, center 50% = OK
                if (oledRect.contains(upX, upY)) {
                    float rel = (upX - oledRect.left) / Math.max(1f, oledRect.width());
                    if (rel < 0.24f) {
                        slideDir = -1;
                        listener.onStep(-1);
                    } else if (rel > 0.76f) {
                        slideDir = 1;
                        listener.onStep(1);
                    } else {
                        listener.onSelect();
                    }
                    performClick();
                    return true;
                }
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
