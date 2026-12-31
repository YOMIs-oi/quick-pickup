package com.fairycrane.handycode;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java 1D courier barcode decoder (Code 128 A/B/C + Code 39).
 * Decodes directly from Camera2 Y-plane grayscale frames across multiple
 * horizontal and vertical scanlines (normal and reversed) with strict
 * Code 128 modulo-103 checksum validation to prevent false positives.
 */
public final class BarcodeDecoder {
    private BarcodeDecoder() {}

    /** Standard Code 128 bar/space module widths for symbols 0..106 (6 elements each; 106 Stop has 7). */
    private static final int[][] CODE128_PATTERNS = {
        {2,1,2,2,2,2}, {2,2,2,1,2,2}, {2,2,2,2,2,1}, {1,2,1,2,2,3}, {1,2,1,3,2,2},
        {1,3,1,2,2,2}, {1,2,2,2,1,3}, {1,2,2,3,1,2}, {1,3,2,2,1,2}, {2,2,1,2,1,3},
        {2,2,1,3,1,2}, {2,3,1,2,1,2}, {1,1,2,2,3,2}, {1,2,2,1,3,2}, {1,2,2,2,3,1},
        {1,1,3,2,2,2}, {1,2,3,1,2,2}, {1,2,3,2,2,1}, {2,2,3,2,1,1}, {2,2,1,1,3,2},
        {2,2,1,2,3,1}, {2,1,3,2,1,2}, {2,2,3,1,1,2}, {3,1,2,1,3,1}, {3,1,1,2,2,2},
        {3,2,1,1,2,2}, {3,2,1,2,2,1}, {3,1,2,2,1,2}, {3,2,2,1,1,2}, {3,2,2,2,1,1},
        {2,1,2,1,2,3}, {2,1,2,3,2,1}, {2,3,2,1,2,1}, {1,1,1,3,2,3}, {1,3,1,1,2,3},
        {1,3,1,3,2,1}, {1,1,2,3,1,3}, {1,3,2,1,1,3}, {1,3,2,3,1,1}, {2,1,1,3,1,3},
        {2,3,1,1,1,3}, {2,3,1,3,1,1}, {1,1,2,1,3,3}, {1,1,2,3,3,1}, {1,3,2,1,3,1},
        {1,1,3,1,2,3}, {1,1,3,3,2,1}, {1,3,3,1,2,1}, {3,1,3,1,2,1}, {2,1,1,3,3,1},
        {2,3,1,1,3,1}, {2,1,3,1,1,3}, {2,1,3,3,1,1}, {2,1,3,1,3,1}, {3,1,1,1,2,3},
        {3,1,1,3,2,1}, {3,3,1,1,2,1}, {3,1,2,1,1,3}, {3,1,2,3,1,1}, {3,3,2,1,1,1},
        {3,1,4,1,1,1}, {2,2,1,4,1,1}, {4,3,1,1,1,1}, {1,1,1,2,2,4}, {1,1,1,4,2,2},
        {1,2,1,1,2,4}, {1,2,1,4,2,1}, {1,4,1,1,2,2}, {1,4,1,2,2,1}, {1,1,2,2,1,4},
        {1,1,2,4,1,2}, {1,2,2,1,1,4}, {1,2,2,4,1,1}, {1,4,2,1,1,2}, {1,4,2,2,1,1},
        {2,4,1,2,1,1}, {2,2,1,1,1,4}, {4,1,3,1,1,1}, {2,4,1,1,1,2}, {1,3,4,1,1,1},
        {1,1,1,2,4,2}, {1,2,1,1,4,2}, {1,2,1,2,4,1}, {1,1,4,2,1,2}, {1,2,4,1,1,2},
        {1,2,4,2,1,1}, {4,1,1,2,1,2}, {4,2,1,1,1,2}, {4,2,1,2,1,1}, {2,1,2,1,4,1},
        {2,1,4,1,2,1}, {4,1,2,1,2,1}, {1,1,1,1,4,3}, {1,1,1,3,4,1}, {1,3,1,1,4,1},
        {1,1,4,1,1,3}, {1,1,4,3,1,1}, {4,1,1,1,1,3}, {4,1,1,3,1,1}, {1,1,3,1,4,1},
        {1,1,4,1,3,1}, {3,1,1,1,4,1}, {4,1,1,1,3,1},
        {2,1,1,4,1,2}, // 103: START A
        {2,1,1,2,1,4}, // 104: START B
        {2,1,1,2,3,2}, // 105: START C
        {2,3,3,1,1,1,2} // 106: STOP
    };

    private static final String CODE39_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%*";
    private static final int[] CODE39_ENCODINGS = {
        0x034, 0x121, 0x061, 0x160, 0x031, 0x130, 0x070, 0x025, 0x124, 0x064, // 0-9
        0x109, 0x049, 0x148, 0x019, 0x118, 0x058, 0x00D, 0x10C, 0x04C, 0x01C, // A-J
        0x103, 0x043, 0x142, 0x013, 0x112, 0x052, 0x007, 0x106, 0x046, 0x016, // K-T
        0x181, 0x0C1, 0x1C0, 0x091, 0x190, 0x0D0, 0x085, 0x184, 0x0C4, 0x0A8, // U-Z, -, ., space, $
        0x0A2, 0x08A, 0x02A, 0x094 // /, +, %, *
    };

    /**
     * Scans a Y-plane grayscale camera frame for a courier waybill barcode.
     * Samples multiple horizontal and vertical lines around the center crop.
     */
    public static String decodeYPlane(byte[] yData, int width, int height, int rowStride) {
        if (yData == null || width < 64 || height < 64 || rowStride < width) return "";
        int[] line = new int[Math.max(width, height)];

        // Horizontal scanlines around center (covers landscape/portrait barcodes aligned with viewfinder)
        int[] hRatios = {50, 44, 56, 38, 62, 32, 68};
        int hLeft = width / 12;
        int hLen = width - 2 * hLeft;
        for (int r : hRatios) {
            int y = (height * r) / 100;
            int offset = y * rowStride + hLeft;
            if (offset + hLen > yData.length) continue;
            for (int x = 0; x < hLen; x++) {
                line[x] = yData[offset + x] & 0xFF;
            }
            String hit = decodeScanline(line, hLen);
            if (!hit.isEmpty()) return hit;
        }

        // Vertical scanlines (covers rotated shipping labels held vertically)
        int[] vRatios = {50, 42, 58, 34, 66};
        int vTop = height / 12;
        int vLen = height - 2 * vTop;
        for (int r : vRatios) {
            int x = (width * r) / 100;
            if (x >= width) continue;
            int actualLen = 0;
            for (int y = 0; y < vLen; y++) {
                int idx = (vTop + y) * rowStride + x;
                if (idx >= yData.length) break;
                line[actualLen++] = yData[idx] & 0xFF;
            }
            String hit = decodeScanline(line, actualLen);
            if (!hit.isEmpty()) return hit;
        }
        return "";
    }

    /** Decodes a single 1D grayscale scanline (0..255) trying normal & reversed orientation. */
    public static String decodeScanline(int[] luminance, int length) {
        if (luminance == null || length < 40) return "";
        // Try adaptive local threshold first (resilient to uneven lighting / shadows on labels),
        // then global midpoint threshold.
        int[] runs = extractBlackWhiteRuns(luminance, length, true);
        String hit = decodeRunsBothWays(runs);
        if (!hit.isEmpty()) return hit;

        runs = extractBlackWhiteRuns(luminance, length, false);
        return decodeRunsBothWays(runs);
    }

    private static String decodeRunsBothWays(int[] runs) {
        if (runs == null || runs.length < 25) return "";
        String hit = decodeCode128Runs(runs);
        if (!hit.isEmpty()) return hit;
        int[] rev = reverseRuns(runs);
        hit = decodeCode128Runs(rev);
        if (!hit.isEmpty()) return hit;

        hit = decodeCode39Runs(runs);
        if (!hit.isEmpty()) return hit;
        return decodeCode39Runs(rev);
    }

    /**
     * Converts a 1D luminance line into alternating run lengths starting with a BLACK bar.
     * Index 0, 2, 4... = black bars; index 1, 3, 5... = white spaces.
     */
    private static int[] extractBlackWhiteRuns(int[] lum, int len, boolean adaptive) {
        int min = 255, max = 0;
        for (int i = 0; i < len; i++) {
            int v = lum[i];
            if (v < min) min = v;
            if (v > max) max = v;
        }
        if (max - min < 28) return null; // Too flat / low contrast

        boolean[] black = new boolean[len];
        if (adaptive) {
            // Sliding window prefix sum for local mean threshold (window ~ len/14, clamped 24..72)
            int halfWin = Math.max(12, Math.min(36, len / 28));
            int[] prefix = new int[len + 1];
            for (int i = 0; i < len; i++) prefix[i + 1] = prefix[i] + lum[i];
            int globalMid = (min + max) / 2;
            for (int i = 0; i < len; i++) {
                int lo = Math.max(0, i - halfWin);
                int hi = Math.min(len, i + halfWin + 1);
                int localMean = (prefix[hi] - prefix[lo]) / (hi - lo);
                // Blend local mean with global midpoint so wide quiet zones don't produce noise bars
                int thresh = (localMean * 3 + globalMid) / 4 - 4;
                black[i] = lum[i] < thresh;
            }
        } else {
            int thresh = (min + max) / 2;
            for (int i = 0; i < len; i++) {
                black[i] = lum[i] < thresh;
            }
        }

        // Skip leading white pixels so run[0] is guaranteed to be a BLACK bar
        int pos = 0;
        while (pos < len && !black[pos]) pos++;
        if (pos >= len) return null;

        int[] tmp = new int[Math.min(len, 600)];
        int count = 0;
        boolean cur = true;
        int run = 0;
        for (int i = pos; i < len; i++) {
            if (black[i] == cur) {
                run++;
            } else {
                if (count >= tmp.length) break;
                tmp[count++] = run;
                cur = black[i];
                run = 1;
            }
        }
        if (run > 0 && count < tmp.length) tmp[count++] = run;
        int[] out = new int[count];
        System.arraycopy(tmp, 0, out, 0, count);
        return out;
    }

    private static int[] reverseRuns(int[] runs) {
        // Ensure reversed array also starts with a BLACK bar (original even index)
        int end = (runs.length % 2 == 1) ? runs.length - 1 : runs.length - 2;
        if (end < 0) return new int[0];
        int[] rev = new int[end + 1];
        for (int i = 0; i <= end; i++) {
            rev[i] = runs[end - i];
        }
        return rev;
    }

    /** Decodes Code 128 from alternating black/white runs (starting with black at index 0). */
    private static String decodeCode128Runs(int[] runs) {
        int n = runs.length;
        // Try every black bar start offset (even indices)
        for (int start = 0; start + 24 < n; start += 2) {
            int startCode = matchCode128Symbol(runs, start, 103, 105);
            if (startCode < 103) continue;

            // Verify quiet zone before start if not at very beginning
            if (start >= 2) {
                int symWidth = runs[start] + runs[start + 1] + runs[start + 2]
                    + runs[start + 3] + runs[start + 4] + runs[start + 5];
                if (runs[start - 1] * 11 < symWidth * 3) continue; // need at least ~3 modules quiet zone
            }

            List<Integer> codes = new ArrayList<>(32);
            codes.add(startCode);
            int pos = start + 6;
            boolean stopped = false;
            while (pos + 6 <= n && codes.size() < 64) {
                if (pos + 7 <= n && isCode128Stop(runs, pos)) {
                    stopped = true;
                    break;
                }
                int sym = matchCode128Symbol(runs, pos, 0, 102);
                if (sym < 0) break;
                codes.add(sym);
                pos += 6;
            }
            if (!stopped || codes.size() < 4) continue;

            // Verify modulo-103 checksum: (start + sum(i * code[i])) % 103 == checkCode
            int checkIndex = codes.size() - 1;
            int expectedCheck = codes.get(checkIndex);
            int sum = codes.get(0);
            for (int i = 1; i < checkIndex; i++) {
                sum += codes.get(i) * i;
            }
            if (sum % 103 != expectedCheck) continue;

            String decoded = interpretCode128(codes, checkIndex);
            if (isValidBarcodePayload(decoded)) return decoded;
        }
        return "";
    }

    private static int matchCode128Symbol(int[] runs, int offset, int minCode, int maxCode) {
        int total = 0;
        for (int i = 0; i < 6; i++) total += runs[offset + i];
        if (total < 6) return -1;
        float unit = total / 11.0f;
        int bestCode = -1;
        float bestErr = 2.6f; // strict normalized error ceiling
        for (int code = minCode; code <= maxCode; code++) {
            int[] pat = CODE128_PATTERNS[code];
            float err = 0f;
            boolean ok = true;
            for (int i = 0; i < 6; i++) {
                float diff = Math.abs(runs[offset + i] / unit - pat[i]);
                if (diff > 0.72f) { ok = false; break; }
                err += diff;
            }
            if (ok && err < bestErr) {
                bestErr = err;
                bestCode = code;
            }
        }
        return bestCode;
    }

    private static boolean isCode128Stop(int[] runs, int offset) {
        int total = 0;
        for (int i = 0; i < 7; i++) total += runs[offset + i];
        if (total < 7) return false;
        float unit = total / 13.0f;
        int[] pat = CODE128_PATTERNS[106];
        float err = 0f;
        for (int i = 0; i < 7; i++) {
            float diff = Math.abs(runs[offset + i] / unit - pat[i]);
            if (diff > 0.75f) return false;
            err += diff;
        }
        return err < 2.9f;
    }

    private static String interpretCode128(List<Integer> codes, int endExclusive) {
        int set = codes.get(0); // 103=A, 104=B, 105=C
        StringBuilder sb = new StringBuilder();
        boolean shiftNext = false;
        for (int i = 1; i < endExclusive; i++) {
            int c = codes.get(i);
            int activeSet = set;
            if (shiftNext) {
                activeSet = (set == 103) ? 104 : 103;
                shiftNext = false;
            }
            if (activeSet == 105) { // Code C (digits 00..99)
                if (c < 100) {
                    if (c < 10) sb.append('0');
                    sb.append(c);
                } else if (c == 100) {
                    set = 104;
                } else if (c == 101) {
                    set = 103;
                }
            } else if (activeSet == 104) { // Code B (ASCII 32..127)
                if (c < 95) {
                    sb.append((char) (c + 32));
                } else if (c == 98) {
                    shiftNext = true;
                } else if (c == 99) {
                    set = 105;
                } else if (c == 101) {
                    set = 103;
                }
            } else { // Code A (ASCII 32..95, control chars 0..31)
                if (c < 64) {
                    sb.append((char) (c + 32));
                } else if (c == 98) {
                    shiftNext = true;
                } else if (c == 99) {
                    set = 105;
                } else if (c == 100) {
                    set = 104;
                }
            }
        }
        return sb.toString().trim();
    }

    /** Fallback decoder for Code 39 barcodes (used on some EMS / postal labels). */
    private static String decodeCode39Runs(int[] runs) {
        int n = runs.length;
        for (int start = 0; start + 29 <= n; start += 2) {
            if (matchCode39Char(runs, start) != '*') continue;
            StringBuilder sb = new StringBuilder();
            int pos = start + 10; // 9 elements + 1 inter-character narrow space
            boolean stopped = false;
            while (pos + 9 <= n && sb.length() < 36) {
                char ch = matchCode39Char(runs, pos);
                if (ch == 0) break;
                if (ch == '*') {
                    stopped = true;
                    break;
                }
                sb.append(ch);
                pos += 10;
            }
            if (stopped) {
                String decoded = sb.toString().trim();
                if (isValidBarcodePayload(decoded)) return decoded;
            }
        }
        return "";
    }

    private static char matchCode39Char(int[] runs, int offset) {
        int min = Integer.MAX_VALUE, max = 0;
        for (int i = 0; i < 9; i++) {
            int r = runs[offset + i];
            if (r < min) min = r;
            if (r > max) max = r;
        }
        if (min <= 0 || max < min * 1.5f) return 0;
        float thresh = (min + max) * 0.5f;
        int pattern = 0;
        int wideCount = 0;
        for (int i = 0; i < 9; i++) {
            pattern <<= 1;
            if (runs[offset + i] > thresh) {
                pattern |= 1;
                wideCount++;
            }
        }
        if (wideCount != 3) return 0;
        for (int i = 0; i < CODE39_ENCODINGS.length; i++) {
            if (CODE39_ENCODINGS[i] == pattern) return CODE39_ALPHABET.charAt(i);
        }
        return 0;
    }

    private static boolean isValidBarcodePayload(String raw) {
        if (raw == null) return false;
        String clean = raw.replaceAll("\\s+", "").replace("-", "");
        if (clean.length() < 8 || clean.length() > 32) return false;
        if (!clean.matches("[A-Za-z0-9]+")) return false;
        if (clean.matches("^1[3-9]\\d{9}$")) return false; // reject bare mobile phone
        return true;
    }

    /** Utility used by unit tests to synthesize a Code 128 barcode pixel scanline. */
    public static int[] encodeCode128ScanlineForTest(String text, int modulePx, boolean useCodeCWhenNumeric) {
        List<Integer> syms = new ArrayList<>();
        boolean numeric = useCodeCWhenNumeric && text.matches("\\d+") && text.length() % 2 == 0;
        if (numeric) {
            syms.add(105);
            for (int i = 0; i < text.length(); i += 2) {
                syms.add(Integer.parseInt(text.substring(i, i + 2)));
            }
        } else {
            syms.add(104);
            for (int i = 0; i < text.length(); i++) {
                syms.add(text.charAt(i) - 32);
            }
        }
        int sum = syms.get(0);
        for (int i = 1; i < syms.size(); i++) sum += syms.get(i) * i;
        syms.add(sum % 103);
        syms.add(106);

        int quiet = modulePx * 10;
        List<Integer> pixels = new ArrayList<>();
        for (int i = 0; i < quiet; i++) pixels.add(245);
        for (int sym : syms) {
            int[] pat = CODE128_PATTERNS[sym];
            for (int i = 0; i < pat.length; i++) {
                int lum = (i % 2 == 0) ? 18 : 242;
                for (int k = 0; k < pat[i] * modulePx; k++) pixels.add(lum);
            }
        }
        for (int i = 0; i < quiet; i++) pixels.add(245);
        int[] out = new int[pixels.size()];
        for (int i = 0; i < out.length; i++) out[i] = pixels.get(i);
        return out;
    }
}
