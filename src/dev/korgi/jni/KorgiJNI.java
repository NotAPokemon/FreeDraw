package dev.korgi.jni;

import java.util.List;

import dev.korgi.math.Vector3;
import dev.korgi.ui.DrawingBoard.Stroke;

public class KorgiJNI {

  static {
    System.loadLibrary("hand_draw");
  }

  public static native void initModel(String encoder_path, String decoder_path, String vocab_path);

  private static native String executeModel(boolean[] e, int[] size, float[] x, float[] y);

  public static String getSelectionEquation(List<Stroke> strokes) {
    boolean[] e = new boolean[strokes.size()];
    int[] size = new int[strokes.size()];
    int i = 0;
    int t = 0;
    for (Stroke stroke : strokes) {
      e[i] = stroke.erasing;
      size[i] = stroke.points.size();
      t += stroke.points.size();
      i++;
    }
    float[] x = new float[t];
    float[] y = new float[t];
    i = 0;
    for (Stroke stroke : strokes) {
      for (Vector3 v : stroke.points) {
        x[i] = (float) v.x;
        y[i++] = (float) v.y;
      }
    }
    return executeModel(e, size, x, y);
  }

}
