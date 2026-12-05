package dev.korgi.graphing;

import processing.core.PConstants;
import processing.core.PGraphics;

public final class GraphRenderer {

  public static final int CELL_PX = 2;
  public static final int CURVE_COLOR = 0xFF216EE6;
  public static final float CURVE_WEIGHT = 2.5f;

  private GraphRenderer() {
  }

  public static void drawCurve(PGraphics pg, Graph graph, View view, int top) {
    float[] seg = graph.trace(view, pg.width, pg.height - top, CELL_PX);
    pg.stroke(CURVE_COLOR);
    pg.strokeWeight(CURVE_WEIGHT);
    pg.strokeCap(PConstants.ROUND);
    for (int k = 0; k + 3 < seg.length; k += 4) {
      pg.line(seg[k], seg[k + 1] + top, seg[k + 2], seg[k + 3] + top);
    }

    pg.noStroke();
    pg.fill(CURVE_COLOR);
    pg.textSize(14);
    pg.textAlign(PConstants.LEFT, PConstants.TOP);
    pg.text(graph.label(), 10, top + 8);
  }
}