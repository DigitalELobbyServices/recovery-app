package com.renukai.emilock;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

final class VendorUpiQr {
    private static final int SIZE_PX = 512;

    final Bitmap bitmap;
    final String payee;

    private VendorUpiQr(Bitmap bitmap, String payee) {
        this.bitmap = bitmap;
        this.payee = payee;
    }

    static VendorUpiQr fromUrl(String url) {
        if (url == null || url.length() > 2048) return null;
        String payload = url.trim();
        try {
            URI uri = new URI(payload);
            if (!"upi".equalsIgnoreCase(uri.getScheme()) || !"pay".equalsIgnoreCase(uri.getRawAuthority())
                    || !"".equals(uri.getRawPath()) || uri.getRawFragment() != null
                    || uri.getRawQuery() == null) return null;

            String payee = "";
            Set<String> parameters = new HashSet<>();
            for (String part : uri.getRawQuery().split("&", -1)) {
                int separator = part.indexOf('=');
                if (separator <= 0) return null;
                String name = Uri.decode(part.substring(0, separator)).toLowerCase(Locale.ROOT);
                if (!parameters.add(name)) return null;
                String value = Uri.decode(part.substring(separator + 1));
                if ("pa".equals(name)) payee = value;
                if ("cu".equals(name) && !"INR".equalsIgnoreCase(value)) return null;
            }
            if (!payee.matches("[A-Za-z0-9._+\\-]+@[A-Za-z0-9._\\-]+")) return null;

            // Preserve the server's payload, including any amount or transaction reference.
            BitMatrix matrix = new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, SIZE_PX, SIZE_PX,
                    Collections.singletonMap(EncodeHintType.CHARACTER_SET, "UTF-8"));
            int[] pixels = new int[SIZE_PX * SIZE_PX];
            for (int y = 0; y < SIZE_PX; y++) {
                for (int x = 0; x < SIZE_PX; x++) {
                    pixels[y * SIZE_PX + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bitmap = Bitmap.createBitmap(pixels, SIZE_PX, SIZE_PX, Bitmap.Config.ARGB_8888);
            return new VendorUpiQr(bitmap, payee);
        } catch (URISyntaxException | WriterException | IllegalArgumentException e) {
            return null;
        }
    }
}
