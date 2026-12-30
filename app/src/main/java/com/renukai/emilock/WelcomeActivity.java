package com.renukai.emilock;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

public class WelcomeActivity extends AppCompatActivity {
    private static final String[] SLIDE_ASSETS = {
            "welcome_slide_1.b64", "welcome_slide_2.b64", "welcome_slide_3.b64"
    };

    private LinearLayout indicators;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RecoveryGuardHeader.setContentView(this, R.layout.activity_welcome);
        setupCarousel();

        findViewById(R.id.btnScanActivate).setOnClickListener(v -> {
            if (NetworkUtils.checkInternetOrShowDialog(this)) {
                startActivity(new Intent(this, RecoveryKeyScanActivity.class));
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        RecoveryKeyScanActivity.bindDeviceReleaseButton(this);
    }

    private void setupCarousel() {
        ViewPager2 slider = findViewById(R.id.welcomeSlider);
        indicators = findViewById(R.id.layoutWelcomeIndicators);

        Bitmap[] slides = new Bitmap[SLIDE_ASSETS.length];
        for (int i = 0; i < slides.length; i++) {
            slides[i] = loadSlideImage(SLIDE_ASSETS[i]);
            addIndicator(slider, i, slides.length);
        }

        slider.setAdapter(new SlideAdapter(slides));
        slider.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateIndicators(position);
            }
        });
        updateIndicators(slider.getCurrentItem());
    }

    private void addIndicator(ViewPager2 slider, int page, int pageCount) {
        FrameLayout target = new FrameLayout(this);
        target.setContentDescription(getString(R.string.welcome_go_to_slide, page + 1, pageCount));
        target.setFocusable(true);
        target.setOnClickListener(v -> slider.setCurrentItem(page, true));

        TypedValue feedback = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, feedback, true)) {
            target.setBackgroundResource(feedback.resourceId);
        }

        View pill = new View(this);
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        target.addView(pill, new FrameLayout.LayoutParams(dp(6), dp(6), Gravity.CENTER));
        indicators.addView(target, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private Bitmap loadSlideImage(String assetName) {
        try (InputStream input = getAssets().open(assetName);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            byte[] imageBytes = Base64.decode(output.toByteArray(), Base64.DEFAULT);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length, options);
        } catch (Exception ignored) {
            // Keep the carousel usable if an optional illustration cannot be decoded.
            return null;
        }
    }

    private void updateIndicators(int selectedPage) {
        for (int i = 0; i < indicators.getChildCount(); i++) {
            FrameLayout target = (FrameLayout) indicators.getChildAt(i);
            boolean selected = i == selectedPage;
            target.setSelected(selected);
            View pill = target.getChildAt(0);
            pill.setBackgroundResource(selected
                    ? R.drawable.welcome_indicator_active
                    : R.drawable.welcome_indicator_inactive);
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) pill.getLayoutParams();
            params.width = dp(selected ? 24 : 6);
            pill.setLayoutParams(params);
        }
    }

    private static final class SlideAdapter extends RecyclerView.Adapter<SlideHolder> {
        private final Bitmap[] slides;

        SlideAdapter(Bitmap[] slides) {
            this.slides = slides;
        }

        @NonNull
        @Override
        public SlideHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View page = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_welcome_slide, parent, false);
            return new SlideHolder(page);
        }

        @Override
        public void onBindViewHolder(@NonNull SlideHolder holder, int position) {
            Bitmap slide = slides[position];
            holder.image.setImageBitmap(slide);
            holder.image.setBackgroundColor(slide == null ? 0 : slide.getPixel(0, 0));
        }

        @Override
        public int getItemCount() {
            return slides.length;
        }
    }

    private static final class SlideHolder extends RecyclerView.ViewHolder {
        final ImageView image;

        SlideHolder(View page) {
            super(page);
            image = page.findViewById(R.id.welcomeSlideImage);
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
