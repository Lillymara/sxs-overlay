package com.lmthings.sxsoverlay;

import android.graphics.Bitmap;
import org.json.JSONArray;

/** The foss build has no Google text reader: the page reads the picture itself. */
class TextReader {
    JSONArray read(Bitmap shot) { return null; }
    void close() {}
}
