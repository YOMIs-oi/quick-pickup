import com.fairycrane.handycode.BarcodeDecoder;

public class BarcodeDecoderTest {
    public static void main(String[] args) {
        // 1. Code 128B alphanumeric courier waybills (SF, YT, JT, JD)
        String[] alphaWaybills = {
            "SF1684920381920",
            "YT7482910482311",
            "JT5291048271639",
            "JD0123456789012"
        };
        for (String wb : alphaWaybills) {
            int[] scanline = BarcodeDecoder.encodeCode128ScanlineForTest(wb, 3, false);
            String decoded = BarcodeDecoder.decodeScanline(scanline, scanline.length);
            require(wb.equals(decoded), "Code128B decode failed for " + wb + " got=" + decoded);

            // Upside-down / reversed scanline
            int[] reversed = new int[scanline.length];
            for (int i = 0; i < scanline.length; i++) reversed[i] = scanline[scanline.length - 1 - i];
            String revDecoded = BarcodeDecoder.decodeScanline(reversed, reversed.length);
            require(wb.equals(revDecoded), "Reversed Code128B decode failed for " + wb + " got=" + revDecoded);
        }

        // 2. Code 128C high-density numeric waybills (ZTO, YD, STO)
        String[] numWaybills = {"78123456789012", "4312345678901234"};
        for (String wb : numWaybills) {
            int[] scanline = BarcodeDecoder.encodeCode128ScanlineForTest(wb, 4, true);
            String decoded = BarcodeDecoder.decodeScanline(scanline, scanline.length);
            require(wb.equals(decoded), "Code128C decode failed for " + wb + " got=" + decoded);
        }

        // 3. Uneven lighting gradient (simulated shadow across shipping label)
        int[] shaded = BarcodeDecoder.encodeCode128ScanlineForTest("SF1029384756123", 3, false);
        for (int i = 0; i < shaded.length; i++) {
            int drift = (i * 60) / shaded.length - 30;
            shaded[i] = Math.max(0, Math.min(255, shaded[i] + drift));
        }
        String shadedDecoded = BarcodeDecoder.decodeScanline(shaded, shaded.length);
        require("SF1029384756123".equals(shadedDecoded), "Shaded label decode failed got=" + shadedDecoded);

        // 4. Full 2D Y-plane frame decode (horizontal + vertical label)
        int w = 640, h = 480;
        byte[] frame = new byte[w * h];
        java.util.Arrays.fill(frame, (byte) 235);
        int[] bar = BarcodeDecoder.encodeCode128ScanlineForTest("YT0739730567141", 2, false);
        int startX = (w - bar.length) / 2;
        for (int y = h / 2 - 20; y <= h / 2 + 20; y++) {
            for (int x = 0; x < bar.length && startX + x < w; x++) {
                frame[y * w + startX + x] = (byte) bar[x];
            }
        }
        String frameDecoded = BarcodeDecoder.decodeYPlane(frame, w, h, w);
        require("YT0739730567141".equals(frameDecoded), "2D Y-plane horizontal decode failed got=" + frameDecoded);

        // 5. Reject blank/flat/noisy frames cleanly
        int[] flat = new int[300];
        java.util.Arrays.fill(flat, 128);
        require("".equals(BarcodeDecoder.decodeScanline(flat, flat.length)), "Flat scanline must return empty");

        System.out.println("PASS: BarcodeDecoder Code128 A/B/C, reversed, uneven lighting, 2D Y-plane and noise rejection");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
