package com.lmthings.sxsoverlay;

import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Android's text reader (Google's ML Kit, through Google Play services). The foss build has none. */
class TextReader {
    private TextRecognizer reader;

    /**
     * The screen's words, read on the phone: each word and its box in the picture's pixels. Null if the
     * reader isn't available (no Google Play services, its model still downloading) or takes too long;
     * the page then reads the picture itself.
     */
    JSONArray read(Bitmap shot) {
        try {
            if (reader == null) reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            Text found = Tasks.await(reader.process(InputImage.fromBitmap(shot, 0)), 4, TimeUnit.SECONDS);
            JSONArray words = new JSONArray();
            for (Text.TextBlock block : found.getTextBlocks())
                for (Text.Line line : block.getLines())
                    for (Text.Element word : line.getElements()) {
                        Rect box = word.getBoundingBox();
                        if (box == null) continue;
                        words.put(new JSONObject().put("t", word.getText()).put("x0", box.left).put("y0", box.top).put("x1", box.right).put("y1", box.bottom));
                    }
            return words;
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    void close() {
        if (reader != null) reader.close();
        reader = null;
    }
}
