package dev.korgi.graphing;

import java.util.Arrays;

import dev.korgi.graphing.Compiler.Fn;

public class Graph {

  private static final int BISECT_STEPS = 10;

  private final String label;
  private final char horizontal;
  private final char vertical;
  private final Fn f;

  Graph(String label, char horizontal, char vertical, Fn f) {
    this.label = label;
    this.horizontal = horizontal;
    this.vertical = vertical;
    this.f = f;
  }

  public String label() {
    return label;
  }

  public char horizontalVariable() {
    return horizontal;
  }

  public char verticalVariable() {
    return vertical;
  }

  public double valueAt(double x, double y) {
    return f.apply(x, y);
  }

  public float[] trace(View view, int width, int height, int cellPx) {
    if (width <= 0 || height <= 0) {
      return new float[0];
    }
    final int cell = Math.max(1, cellPx);
    final int cols = (width + cell - 1) / cell;
    final int rows = (height + cell - 1) / cell;
    final int stride = cols + 1;

    double[] val = new double[stride * (rows + 1)];
    for (int j = 0; j <= rows; j++) {
      double y = view.mathY(j * cell, height);
      for (int i = 0; i <= cols; i++) {
        val[j * stride + i] = finiteOrNaN(f.apply(view.mathX(i * cell, width), y));
      }
    }

    double[] hx = new double[cols * (rows + 1)];
    for (int j = 0; j <= rows; j++) {
      for (int i = 0; i < cols; i++) {
        double a = val[j * stride + i];
        double b = val[j * stride + i + 1];
        hx[j * cols + i] = crosses(a, b)
            ? root(true, j * cell, i * cell, (i + 1) * cell, a, b, view, width, height)
            : Double.NaN;
      }
    }
    double[] vy = new double[stride * rows];
    for (int j = 0; j < rows; j++) {
      for (int i = 0; i <= cols; i++) {
        double a = val[j * stride + i];
        double b = val[(j + 1) * stride + i];
        vy[j * stride + i] = crosses(a, b)
            ? root(false, i * cell, j * cell, (j + 1) * cell, a, b, view, width, height)
            : Double.NaN;
      }
    }

    Segments out = new Segments();
    double[] p = new double[4];
    for (int j = 0; j < rows; j++) {
      for (int i = 0; i < cols; i++) {
        double top = hx[j * cols + i];
        double bottom = hx[(j + 1) * cols + i];
        double left = vy[j * stride + i];
        double right = vy[j * stride + i + 1];
        boolean hasT = !Double.isNaN(top);
        boolean hasB = !Double.isNaN(bottom);
        boolean hasL = !Double.isNaN(left);
        boolean hasR = !Double.isNaN(right);
        int count = (hasT ? 1 : 0) + (hasB ? 1 : 0) + (hasL ? 1 : 0) + (hasR ? 1 : 0);

        if (count < 2 || count == 3) {
          continue;
        }
        double x0 = i * cell;
        double x1 = x0 + cell;
        double y0 = j * cell;
        double y1 = y0 + cell;

        if (count == 4) {
          double fc = sample((x0 + x1) / 2, (y0 + y1) / 2, view, width, height);
          if (Double.isNaN(fc)) {
            continue;
          }
          boolean topLeftNegative = val[j * stride + i] < 0;
          if ((fc < 0) == topLeftNegative) {
            out.add(top, y0, x1, right);
            out.add(bottom, y1, x0, left);
          } else {
            out.add(top, y0, x0, left);
            out.add(bottom, y1, x1, right);
          }
          continue;
        }

        int k = 0;
        if (hasT) {
          p[k++] = top;
          p[k++] = y0;
        }
        if (hasR) {
          p[k++] = x1;
          p[k++] = right;
        }
        if (hasB) {
          p[k++] = bottom;
          p[k++] = y1;
        }
        if (hasL) {
          p[k++] = x0;
          p[k++] = left;
        }
        out.add(p[0], p[1], p[2], p[3]);
      }
    }
    return out.toArray();
  }

  private static boolean crosses(double a, double b) {
    return !Double.isNaN(a) && !Double.isNaN(b) && (a < 0) != (b < 0);
  }

  private double root(boolean horizontalEdge, double fixed, double lo, double hi,
      double a, double b, View view, int w, int h) {
    boolean loNegative = a < 0;
    for (int step = 0; step < BISECT_STEPS; step++) {
      double mid = 0.5 * (lo + hi);
      double fm = horizontalEdge ? sample(mid, fixed, view, w, h) : sample(fixed, mid, view, w, h);
      if (Double.isNaN(fm)) {
        return Double.NaN;
      }
      if ((fm < 0) == loNegative) {
        lo = mid;
      } else {
        hi = mid;
      }
    }
    double r = 0.5 * (lo + hi);
    double fr = horizontalEdge ? sample(r, fixed, view, w, h) : sample(fixed, r, view, w, h);
    if (Double.isNaN(fr) || Math.abs(fr) > Math.max(Math.abs(a), Math.abs(b))) {
      return Double.NaN;
    }
    return r;
  }

  private double sample(double px, double py, View view, int w, int h) {
    return finiteOrNaN(f.apply(view.mathX(px, w), view.mathY(py, h)));
  }

  private static double finiteOrNaN(double v) {
    return Double.isFinite(v) ? v : Double.NaN;
  }

  private static final class Segments {
    private float[] data = new float[4096];
    private int size;

    void add(double x0, double y0, double x1, double y1) {
      if (size + 4 > data.length) {
        data = Arrays.copyOf(data, data.length * 2);
      }
      data[size++] = (float) x0;
      data[size++] = (float) y0;
      data[size++] = (float) x1;
      data[size++] = (float) y1;
    }

    float[] toArray() {
      return Arrays.copyOf(data, size);
    }
  }
}