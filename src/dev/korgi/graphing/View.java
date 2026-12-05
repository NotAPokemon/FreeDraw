package dev.korgi.graphing;

public final class View {

  private static final double MIN_SCALE = 1e-6;
  private static final double MAX_SCALE = 1e9;

  public double centerX = 0;
  public double centerY = 0;
  public double scale = 50;

  public double mathX(double px, int width) {
    return centerX + (px - width / 2.0) / scale;
  }

  public double mathY(double py, int height) {
    return centerY - (py - height / 2.0) / scale;
  }

  public double pixelX(double x, int width) {
    return (x - centerX) * scale + width / 2.0;
  }

  public double pixelY(double y, int height) {
    return height / 2.0 - (y - centerY) * scale;
  }

  public void pan(double dxPixels, double dyPixels) {
    centerX -= dxPixels / scale;
    centerY += dyPixels / scale;
  }

  public void zoom(double factor, double px, double py, int width, int height) {
    double mx = mathX(px, width);
    double my = mathY(py, height);
    scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale * factor));
    centerX = mx - (px - width / 2.0) / scale;
    centerY = my + (py - height / 2.0) / scale;
  }

  public void reset() {
    centerX = 0;
    centerY = 0;
    scale = 50;
  }
}