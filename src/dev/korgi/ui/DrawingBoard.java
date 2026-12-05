package dev.korgi.ui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.imageio.ImageIO;

import dev.korgi.graphing.Graph;
import dev.korgi.graphing.GraphRenderer;
import dev.korgi.graphing.Grapher;
import dev.korgi.graphing.View;
import dev.korgi.jni.KorgiJNI;
import dev.korgi.json.JSONObject;
import dev.korgi.math.Vector3;
import processing.core.PGraphics;
import processing.core.PImage;

public class DrawingBoard extends GUI {

  private static final int PROJECT_MAGIC = 0x46524457;
  private static final int PROJECT_VERSION = 2;
  private static final long MAX_PROJECT_SIZE = 512L * 1024 * 1024;
  private static final int MAX_PAGE_COUNT = 1000;
  private static final int MAX_STROKES_PER_PAGE = 100_000;
  private static final int MAX_POINTS_PER_STROKE = 1_000_000;
  private static final long MAX_IMAGE_PIXELS = 100_000_000L;
  private static final int MAX_HISTORY_STATES = 50;
  private static final int TOOLBAR_HEIGHT = 50;
  private static final int PAGE_CONTROLS_Y_OFFSET = 44;
  private static final int PAGE_BUTTON_HEIGHT = 34;
  private static final int GRAPH_SPACING = 50;
  private static final int GRAPH_LABEL_INTERVAL = 1;
  private static final int GRAPH_MAJOR_EVERY = 5;
  private static final int GRAPH_TICK = 4;
  private static final int GRAPH_ARROW_SIZE = 9;
  private static final int GRAPH_LABEL_SIZE = 11;
  private static final int GRAPH_MINOR_COLOR = 0xFFE8ECF2;
  private static final int GRAPH_MAJOR_COLOR = 0xFFCDD5E0;
  private static final int GRAPH_AXIS_COLOR = 0xFF3F4B5C;
  private static final int GRAPH_LABEL_COLOR = 0xFF5B6779;

  private static final View GRAPH_VIEW = new View();

  static {
    GRAPH_VIEW.scale = GRAPH_SPACING;
  }

  private static final float DRAW_WIDTH = 4;
  private static final float ERASE_WIDTH = 24;
  private static final int PREVIOUS_X = 12;
  private static final int PREVIOUS_WIDTH = 34;
  private static final int PAGE_NUMBER_X = 52;
  private static final int PAGE_NUMBER_WIDTH = 64;
  private static final int NEXT_X = 122;
  private static final int NEXT_WIDTH = 34;
  private static final int DELETE_X = 166;
  private static final int ADD_X = 222;
  private static final int PAGE_ACTION_WIDTH = 48;

  private final List<Page> pages = new ArrayList<>();
  private final Deque<HistoryState> undoHistory = new ArrayDeque<>();
  private final Deque<HistoryState> redoHistory = new ArrayDeque<>();
  private final Queue<java.io.File> pendingImages = new ConcurrentLinkedQueue<>();
  private int currentPageIndex;
  private boolean drawing;
  private boolean erasing;
  private boolean panning;
  private boolean selectMode;
  private boolean selectingRegion;
  private boolean movingSelection;
  private boolean selectionMoveRecorded;
  private Stroke activeStroke;
  private Vector3 selectionStart;
  private Vector3 selectionEnd;
  private Vector3 lastSelectionPoint;
  private Rectangle2D.Float selectionBounds;
  private final List<Stroke> selectedStrokes = new ArrayList<>();
  private final List<Stroke> selectionClipboard = new ArrayList<>();
  private Rectangle2D.Float clipboardBounds;
  private PGraphics graphLayer;

  public DrawingBoard() {
    pages.add(new Page());
    final String basePath = "/Users/arvankadkol/Documents/Github/FreeDraw/hand-draw/r3-onnx/";
    KorgiJNI.initModel(basePath + "encoder.onnx", basePath + "decoder.onnx", basePath + "vocab.json");
  }

  @Override
  protected void drawGUI() {
    loadPendingImages();

    Page page = getCurrentPage();
    screen.noStroke();
    screen.fill(255);
    screen.rect(0, TOOLBAR_HEIGHT, screen.width, screen.height - TOOLBAR_HEIGHT);

    if (page.background != null) {
      drawPageBackground(page.background);
    }

    if (page.graphMode) {
      drawGraph();
      drawGraphCurve(page);
      drawGraphError(page);
    }

    drawAnnotations(page);
    drawSelection();
    drawPageControls();
  }

  @Override
  protected void createStyleSheet() {
    addButtonStyles("page-control", 0xFFE7EAF0, 0xFFD9DEE8, 0xFF303846);
    addButtonStyles("page-delete", 0xFFDC4C4C, 0xFFC83D3D, 0xFFFFFFFF);
    addButtonStyles("page-add", 0xFF3478F6, 0xFF2868DE, 0xFFFFFFFF);
    stylesheet.set("page-number", new JSONObject()
        .set("bg", 0xFF303846)
        .set("txtAlignX", Screen.CENTER)
        .set("txtAlignY", Screen.CENTER));
  }

  @Override
  protected void onClick() {
    if (screen.mouseY < TOOLBAR_HEIGHT || screen.mouseY >= screen.height) {
      return;
    }
    if (handlePageControlClick()) {
      cancelEvent();
      return;
    }

    if (panning) {
      cancelEvent();
      return;
    }

    if (selectMode) {
      Vector3 clickPoint = new Vector3(screen.mouseX, screen.mouseY, 0);
      if (selectionBounds != null && selectionBounds.contains(clickPoint.x, clickPoint.y)) {
        movingSelection = true;
        selectionMoveRecorded = false;
        lastSelectionPoint = clickPoint;
      } else {
        selectingRegion = true;
        selectionStart = clickPoint;
        selectionEnd = clickPoint;
        selectionBounds = null;
        selectedStrokes.clear();
      }
      cancelEvent();
      return;
    }

    drawing = true;
    recordEdit();
    activeStroke = new Stroke(erasing);
    activeStroke.points.add(new Vector3(screen.mouseX, screen.mouseY, 0));
    Page page = getCurrentPage();
    page.strokes.add(activeStroke);
    page.annotationsDirty = true;
    cancelEvent();
  }

  @Override
  protected void onClickOff() {
    drawing = false;
    activeStroke = null;
    if (selectingRegion) {
      finishSelection();
    }
    selectingRegion = false;
    movingSelection = false;
    selectionMoveRecorded = false;
    lastSelectionPoint = null;
  }

  @Override
  @SuppressWarnings("deprecation")
  protected void onKeyPress() {
    if (screen.keyEvent == null) {
      return;
    }

    char pressed = Character.toLowerCase(screen.keyEvent.getKey());
    boolean commandDown = screen.keyEvent.isMetaDown() || screen.keyEvent.isControlDown();
    if (commandDown && pressed == 'z' && screen.keyEvent.isShiftDown()) {
      redo();
    } else if (commandDown && pressed == 'z') {
      undo();
    } else if (commandDown && pressed == 'c') {
      copySelection();
    } else if (commandDown && pressed == 'v') {
      pasteSelection();
    } else if (commandDown && pressed == 'x') {
      cutSelection();
    } else if (pressed == 'g') {
      if (selectedStrokes.isEmpty())
        return;
      String equation = KorgiJNI.getSelectionEquation(selectedStrokes);
      Graph[] context = new Graph[0];
      if (equation.contains("?")) {
        String[] exprs = equation.split("?");
        context = new Graph[exprs.length - 1];
        for (int i = 0; i < exprs.length; i++) {
          if (i == 0) {
            continue;
          }
          context[i - 1] = Grapher.construct_context(exprs[i]);
        }
      }
      System.out.println(equation);
      setGraphMode(true);
      Grapher.graph(getCurrentPage(), context, equation);

    } else if (screen.keyEvent.getKeyCode() == KeyEvent.VK_DELETE
        || screen.keyEvent.getKeyCode() == KeyEvent.VK_BACK_SPACE
        || pressed == 127 || pressed == 8) {
      deleteSelection();
    } else {
      return;
    }
    cancelEvent();
  }

  void onMouseDrag() {
    if (panning) {
      return;
    }

    if (selectMode) {
      if (selectingRegion) {
        selectionEnd = new Vector3(screen.mouseX, screen.mouseY, 0);
      } else if (movingSelection && !selectedStrokes.isEmpty()) {
        if (!selectionMoveRecorded) {
          recordEdit();
          selectionMoveRecorded = true;
        }
        moveSelection(screen.mouseX - lastSelectionPoint.x, screen.mouseY - lastSelectionPoint.y);
        lastSelectionPoint = new Vector3(screen.mouseX, screen.mouseY, 0);
      }
      return;
    }

    if (!drawing || activeStroke == null) {
      return;
    }

    if (screen.mouseY < TOOLBAR_HEIGHT || screen.mouseY >= screen.height
        || isPageControlsArea(screen.mouseX, screen.mouseY)) {
      activeStroke = null;
      return;
    }

    if (activeStroke.points.isEmpty()) {
      activeStroke = new Stroke(erasing);
      activeStroke.points.add(new Vector3(screen.mouseX, screen.mouseY, 0));
      Page page = getCurrentPage();
      page.strokes.add(activeStroke);
      page.annotationsDirty = true;
      return;
    }

    activeStroke.points.add(new Vector3(screen.mouseX, screen.mouseY, 0));
    getCurrentPage().annotationsDirty = true;
  }

  void setErasing(boolean erasing) {
    this.erasing = erasing;
  }

  void setPanningMode(boolean panning) {
    this.panning = panning;
    if (panning) {
      drawing = false;
      activeStroke = null;
      setSelectMode(false);
    }
  }

  boolean isPanningMode() {
    return panning;
  }

  void setSelectMode(boolean selectMode) {
    this.selectMode = selectMode;
    selectingRegion = false;
    movingSelection = false;
    if (!selectMode) {
      selectionStart = null;
      selectionEnd = null;
    }
  }

  void setGraphMode(boolean graphMode) {
    Page page = getCurrentPage();
    if (page.graphMode == graphMode) {
      return;
    }
    recordEdit();
    page.graphMode = graphMode;
  }

  void clear() {
    Page page = getCurrentPage();
    if (page.strokes.isEmpty()) {
      return;
    }
    recordEdit();
    page.strokes.clear();
    page.annotationsDirty = true;
    activeStroke = null;
    selectedStrokes.clear();
    selectionBounds = null;
  }

  void copySelection() {
    if (selectedStrokes.isEmpty() || selectionBounds == null) {
      return;
    }

    selectionClipboard.clear();
    for (Stroke stroke : selectedStrokes) {
      selectionClipboard.add(copyStroke(stroke, 0, 0));
    }
    clipboardBounds = copyBounds(selectionBounds);
  }

  private void cutSelection() {
    copySelection();
    deleteSelection();
  }

  private void deleteSelection() {
    if (selectedStrokes.isEmpty()) {
      return;
    }
    recordEdit();
    getCurrentPage().strokes.removeAll(selectedStrokes);
    getCurrentPage().annotationsDirty = true;
    selectedStrokes.clear();
    selectionBounds = null;
  }

  void pasteSelection() {
    if (selectionClipboard.isEmpty() || clipboardBounds == null) {
      return;
    }

    recordEdit();
    Page page = getCurrentPage();
    float offsetX = screen.mouseX - clipboardBounds.x;
    float offsetY = screen.mouseY - clipboardBounds.y;
    selectedStrokes.clear();
    for (Stroke stroke : selectionClipboard) {
      Stroke pastedStroke = copyStroke(stroke, offsetX, offsetY);
      page.strokes.add(pastedStroke);
      selectedStrokes.add(pastedStroke);
    }
    selectionBounds = copyBounds(clipboardBounds);
    selectionBounds.x += offsetX;
    selectionBounds.y += offsetY;
    page.annotationsDirty = true;
  }

  void enqueueDroppedImage(java.io.File file) {
    pendingImages.add(file);
  }

  boolean isGraphMode() {
    return getCurrentPage().graphMode;
  }

  void saveProject(File file) throws IOException {
    try (DataOutputStream output = new DataOutputStream(
        new BufferedOutputStream(Files.newOutputStream(file.toPath())))) {
      output.writeInt(PROJECT_MAGIC);
      output.writeInt(PROJECT_VERSION);
      output.writeInt(currentPageIndex);
      output.writeInt(pages.size());

      for (Page page : pages) {
        output.writeBoolean(page.background != null);
        if (page.background != null) {
          byte[] imageBytes = encodeImage(page.background, "png");
          output.writeInt(imageBytes.length);
          output.write(imageBytes);
        }

        output.writeBoolean(page.graphMode);
        output.writeInt(page.strokes.size());
        for (Stroke stroke : page.strokes) {
          output.writeBoolean(stroke.erasing);
          output.writeInt(stroke.points.size());
          for (Vector3 point : stroke.points) {
            output.writeDouble(point.x);
            output.writeDouble(point.y);
          }
        }
      }
    }
  }

  void loadProject(File file) throws IOException {
    long fileSize = Files.size(file.toPath());
    if (fileSize > MAX_PROJECT_SIZE) {
      throw new IOException("Project file is too large.");
    }

    List<Page> loadedPages = new ArrayList<>();
    boolean legacyGraphMode = false;
    int loadedCurrentPage;
    try (DataInputStream input = new DataInputStream(
        new BufferedInputStream(Files.newInputStream(file.toPath())))) {
      if (input.readInt() != PROJECT_MAGIC) {
        throw new IOException("This is not a supported FreeDraw project.");
      }
      int projectVersion = input.readInt();
      if (projectVersion < 1 || projectVersion > PROJECT_VERSION) {
        throw new IOException("This is not a supported FreeDraw project.");
      }
      if (projectVersion == 1) {
        legacyGraphMode = input.readBoolean();
      }
      loadedCurrentPage = input.readInt();
      int pageCount = input.readInt();
      if (pageCount < 1 || pageCount > MAX_PAGE_COUNT
          || loadedCurrentPage < 0 || loadedCurrentPage >= pageCount) {
        throw new IOException("The project contains invalid page information.");
      }

      for (int pageIndex = 0; pageIndex < pageCount; pageIndex++) {
        PImage background = null;
        if (input.readBoolean()) {
          int imageLength = input.readInt();
          if (imageLength <= 0 || imageLength > MAX_PROJECT_SIZE) {
            throw new IOException("The project contains an invalid background image.");
          }
          byte[] imageBytes = new byte[imageLength];
          input.readFully(imageBytes);
          background = decodeImage(imageBytes);
        }

        Page page = new Page(background);
        page.graphMode = projectVersion == 1 ? legacyGraphMode : input.readBoolean();
        int strokeCount = input.readInt();
        if (strokeCount < 0 || strokeCount > MAX_STROKES_PER_PAGE) {
          throw new IOException("The project contains an invalid number of strokes.");
        }
        for (int strokeIndex = 0; strokeIndex < strokeCount; strokeIndex++) {
          Stroke stroke = new Stroke(input.readBoolean());
          int pointCount = input.readInt();
          if (pointCount < 1 || pointCount > MAX_POINTS_PER_STROKE) {
            throw new IOException("The project contains an invalid stroke.");
          }
          for (int pointIndex = 0; pointIndex < pointCount; pointIndex++) {
            float x = input.readFloat();
            float y = input.readFloat();
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
              throw new IOException("The project contains invalid drawing data.");
            }
            stroke.points.add(new Vector3(x, y, 0));
          }
          page.strokes.add(stroke);
        }
        loadedPages.add(page);
      }
    } catch (java.io.EOFException e) {
      throw new IOException("The project file is incomplete.", e);
    }

    pages.clear();
    pages.addAll(loadedPages);
    currentPageIndex = Math.min(loadedCurrentPage, pages.size() - 1);
    undoHistory.clear();
    redoHistory.clear();
    stopDrawing();
  }

  void exportPdf(File file) throws IOException {
    List<BufferedImage> renderedPages = new ArrayList<>(pages.size());
    for (Page page : pages) {
      renderedPages.add(renderPage(page));
    }
    PdfExporter.write(file, renderedPages);
  }

  private byte[] encodeImage(PImage image, String format) throws IOException {
    BufferedImage bufferedImage = toBufferedImage(image);
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    if (!ImageIO.write(bufferedImage, format, output)) {
      throw new IOException("No " + format.toUpperCase(java.util.Locale.ROOT) + " encoder is available.");
    }
    return output.toByteArray();
  }

  private PImage decodeImage(byte[] bytes) throws IOException {
    BufferedImage bufferedImage = ImageIO.read(new ByteArrayInputStream(bytes));
    if (bufferedImage == null || bufferedImage.getWidth() <= 0 || bufferedImage.getHeight() <= 0
        || (long) bufferedImage.getWidth() * bufferedImage.getHeight() > MAX_IMAGE_PIXELS) {
      throw new IOException("The project contains an invalid or oversized background image.");
    }
    PImage image = screen.createImage(bufferedImage.getWidth(), bufferedImage.getHeight(), Screen.ARGB);
    image.loadPixels();
    bufferedImage.getRGB(0, 0, image.width, image.height, image.pixels, 0, image.width);
    image.updatePixels();
    return image;
  }

  private BufferedImage toBufferedImage(PImage image) {
    image.loadPixels();
    BufferedImage bufferedImage = new BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB);
    bufferedImage.setRGB(0, 0, image.width, image.height, image.pixels, 0, image.width);
    return bufferedImage;
  }

  private BufferedImage renderPage(Page page) {
    int canvasHeight = screen.height - TOOLBAR_HEIGHT;
    BufferedImage result = new BufferedImage(screen.width, canvasHeight, BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = result.createGraphics();
    graphics.setColor(Color.WHITE);
    graphics.fillRect(0, 0, result.getWidth(), result.getHeight());
    graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

    if (page.background != null) {
      BufferedImage background = toBufferedImage(page.background);
      float scale = Math.min((float) result.getWidth() / background.getWidth(),
          (float) result.getHeight() / background.getHeight());
      int width = Math.round(background.getWidth() * scale);
      int height = Math.round(background.getHeight() * scale);
      graphics.drawImage(background, (result.getWidth() - width) / 2, (result.getHeight() - height) / 2,
          width, height, null);
    }
    if (page.graphMode) {
      paintGraph(new Graphics2DGraphCanvas(graphics), result.getWidth(), 0, result.getHeight());
      if (page.graph != null) {
        graphics.setColor(new Color(GraphRenderer.CURVE_COLOR, true));
        graphics.setStroke(new BasicStroke(GraphRenderer.CURVE_WEIGHT, BasicStroke.CAP_ROUND,
            BasicStroke.JOIN_ROUND));
        float[] segments = page.graph.trace(GRAPH_VIEW, result.getWidth(), result.getHeight(),
            GraphRenderer.CELL_PX);
        for (int i = 0; i + 3 < segments.length; i += 4) {
          graphics.draw(new Line2D.Float(segments[i], segments[i + 1], segments[i + 2], segments[i + 3]));
        }
      }
    }

    BufferedImage annotations = new BufferedImage(result.getWidth(), result.getHeight(),
        BufferedImage.TYPE_INT_ARGB);
    Graphics2D annotationGraphics = annotations.createGraphics();
    annotationGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    for (Stroke stroke : page.strokes) {
      annotationGraphics.setStroke(new BasicStroke(stroke.erasing ? ERASE_WIDTH : DRAW_WIDTH,
          BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
      annotationGraphics.setComposite(stroke.erasing ? AlphaComposite.Clear : AlphaComposite.SrcOver);
      annotationGraphics.setColor(stroke.erasing ? Color.WHITE : new Color(25, 25, 25));
      if (stroke.points.size() == 1) {
        Vector3 point = stroke.points.get(0);
        int diameter = Math.round(stroke.erasing ? ERASE_WIDTH : DRAW_WIDTH);
        annotationGraphics.fillOval((int) Math.round(point.x - diameter / 2f),
            (int) Math.round(point.y - TOOLBAR_HEIGHT - diameter / 2f), diameter, diameter);
      } else {
        for (int i = 1; i < stroke.points.size(); i++) {
          Vector3 from = stroke.points.get(i - 1);
          Vector3 to = stroke.points.get(i);
          annotationGraphics.drawLine((int) Math.round(from.x), (int) Math.round(from.y - TOOLBAR_HEIGHT),
              (int) Math.round(to.x), (int) Math.round(to.y - TOOLBAR_HEIGHT));
        }
      }
    }
    annotationGraphics.dispose();
    graphics.drawImage(annotations, 0, 0, null);
    graphics.dispose();
    return result;
  }

  private void loadPendingImages() {
    java.io.File file;
    while ((file = pendingImages.poll()) != null) {
      PImage image = screen.loadImage(file.getAbsolutePath());
      if (image == null) {
        System.err.println("Unable to load dropped image: " + file.getAbsolutePath());
        continue;
      }

      stopDrawing();
      recordEdit();
      currentPageIndex++;
      pages.add(currentPageIndex, new Page(image));
    }
  }

  private void drawPageBackground(PImage image) {
    float availableHeight = screen.height - TOOLBAR_HEIGHT;
    float scale = Math.min((float) screen.width / image.width, availableHeight / image.height);
    float width = image.width * scale;
    float height = image.height * scale;
    screen.imageMode(Screen.CORNER);
    screen.image(image, (screen.width - width) / 2f, TOOLBAR_HEIGHT + (availableHeight - height) / 2f,
        width, height);
  }

  private void drawAnnotations(Page page) {
    if (page.annotations == null || page.annotations.width != screen.width
        || page.annotations.height != screen.height) {
      page.annotations = screen.createGraphics(screen.width, screen.height);
      page.annotationsDirty = true;
    }

    if (page.annotationsDirty) {
      page.annotations.beginDraw();
      page.annotations.clear();
      page.annotations.strokeCap(Screen.ROUND);
      for (Stroke stroke : page.strokes) {
        if (stroke.erasing) {
          page.annotations.blendMode(Screen.REPLACE);
          page.annotations.stroke(0, 0);
          page.annotations.strokeWeight(ERASE_WIDTH);
        } else {
          page.annotations.blendMode(Screen.BLEND);
          page.annotations.stroke(25);
          page.annotations.strokeWeight(DRAW_WIDTH);
        }

        if (stroke.points.size() == 1) {
          Vector3 point = stroke.points.get(0);
          page.annotations.point((float) point.x, (float) point.y);
        } else {
          for (int i = 1; i < stroke.points.size(); i++) {
            Vector3 from = stroke.points.get(i - 1);
            Vector3 to = stroke.points.get(i);
            page.annotations.line((float) from.x, (float) from.y, (float) to.x, (float) to.y);
          }
        }
      }
      page.annotations.endDraw();
      page.annotationsDirty = false;
    }

    screen.image(page.annotations, 0, 0);
  }

  private Page getCurrentPage() {
    return pages.get(currentPageIndex);
  }

  private boolean handlePageControlClick() {
    int controlsY = screen.height - PAGE_CONTROLS_Y_OFFSET;
    if (hitTest(PREVIOUS_X, controlsY, PREVIOUS_WIDTH, PAGE_BUTTON_HEIGHT)) {
      if (currentPageIndex > 0) {
        currentPageIndex--;
      }
      stopDrawing();
      return true;
    }
    if (hitTest(NEXT_X, controlsY, NEXT_WIDTH, PAGE_BUTTON_HEIGHT)) {
      if (currentPageIndex < pages.size() - 1) {
        currentPageIndex++;
      }
      stopDrawing();
      return true;
    }
    if (hitTest(DELETE_X, controlsY, PAGE_ACTION_WIDTH, PAGE_BUTTON_HEIGHT)) {
      if (!selectedStrokes.isEmpty()) {
        deleteSelection();
      } else if (pages.size() == 1) {
        if (!getCurrentPage().strokes.isEmpty()) {
          recordEdit();
        }
        getCurrentPage().strokes.clear();
      } else {
        recordEdit();
        pages.remove(currentPageIndex);
        currentPageIndex = Math.max(0, currentPageIndex - 1);
      }
      stopDrawing();
      return true;
    }
    if (hitTest(ADD_X, controlsY, PAGE_ACTION_WIDTH, PAGE_BUTTON_HEIGHT)) {
      newPage();
      return true;
    }
    return isPageControlsArea(screen.mouseX, screen.mouseY);
  }

  private void newPage() {
    recordEdit();
    pages.add(currentPageIndex + 1, new Page());
    currentPageIndex++;
    stopDrawing();
  }

  private boolean isPageControlsArea(float x, float y) {
    return x >= PREVIOUS_X && x <= ADD_X + PAGE_ACTION_WIDTH
        && y >= screen.height - PAGE_CONTROLS_Y_OFFSET
        && y <= screen.height - PAGE_CONTROLS_Y_OFFSET + PAGE_BUTTON_HEIGHT;
  }

  private void stopDrawing() {
    drawing = false;
    activeStroke = null;
    selectingRegion = false;
    movingSelection = false;
    selectionStart = null;
    selectionEnd = null;
    selectionBounds = null;
    selectedStrokes.clear();
    selectionMoveRecorded = false;
  }

  private void finishSelection() {
    if (selectionStart == null || selectionEnd == null) {
      return;
    }

    float left = (float) Math.min(selectionStart.x, selectionEnd.x);
    float right = (float) Math.max(selectionStart.x, selectionEnd.x);
    float top = (float) Math.min(selectionStart.y, selectionEnd.y);
    float bottom = (float) Math.max(selectionStart.y, selectionEnd.y);
    Rectangle2D.Float region = new Rectangle2D.Float(left, top, right - left, bottom - top);
    selectedStrokes.clear();
    selectionBounds = null;

    for (Stroke stroke : getCurrentPage().strokes) {
      boolean intersects = false;
      for (int i = 0; i < stroke.points.size(); i++) {
        Vector3 point = stroke.points.get(i);
        if (point.x >= left && point.x <= right && point.y >= top && point.y <= bottom) {
          intersects = true;
          break;
        }
        if (i > 0) {
          Vector3 previous = stroke.points.get(i - 1);
          if (region.intersectsLine(previous.x, previous.y, point.x, point.y)) {
            intersects = true;
            break;
          }
        }
      }
      if (intersects) {
        selectedStrokes.add(stroke);
        for (Vector3 point : stroke.points) {
          selectionBounds = expandBounds(selectionBounds, (float) point.x, (float) point.y);
        }
      }
    }
    if (selectionBounds != null) {
      selectionBounds.x -= 6;
      selectionBounds.y -= 6;
      selectionBounds.width += 12;
      selectionBounds.height += 12;
    }
    selectionStart = null;
    selectionEnd = null;
  }

  private void moveSelection(double dx, double dy) {
    if (dx == 0 && dy == 0) {
      return;
    }
    for (Stroke stroke : selectedStrokes) {
      for (Vector3 point : stroke.points) {
        point.x += dx;
        point.y += dy;
      }
    }
    selectionBounds.x += dx;
    selectionBounds.y += dy;
    getCurrentPage().annotationsDirty = true;
  }

  private void recordEdit() {
    undoHistory.addLast(captureHistoryState());
    if (undoHistory.size() > MAX_HISTORY_STATES) {
      undoHistory.removeFirst();
    }
    redoHistory.clear();
  }

  private void undo() {
    if (undoHistory.isEmpty()) {
      return;
    }
    redoHistory.addLast(captureHistoryState());
    if (redoHistory.size() > MAX_HISTORY_STATES) {
      redoHistory.removeFirst();
    }
    restoreHistoryState(undoHistory.removeLast());
  }

  private void redo() {
    if (redoHistory.isEmpty()) {
      return;
    }
    undoHistory.addLast(captureHistoryState());
    if (undoHistory.size() > MAX_HISTORY_STATES) {
      undoHistory.removeFirst();
    }
    restoreHistoryState(redoHistory.removeLast());
  }

  private HistoryState captureHistoryState() {
    List<Page> pageCopies = new ArrayList<>(pages.size());
    for (Page page : pages) {
      Page copy = new Page(page.background);
      for (Stroke stroke : page.strokes) {
        copy.strokes.add(copyStroke(stroke, 0, 0));
      }
      copy.graphMode = page.graphMode;
      copy.graph = page.graph;
      copy.graphError = page.graphError;
      pageCopies.add(copy);
    }
    return new HistoryState(pageCopies, currentPageIndex);
  }

  private void restoreHistoryState(HistoryState state) {
    pages.clear();
    pages.addAll(state.pages);
    currentPageIndex = state.currentPageIndex;
    stopDrawing();
    selectionStart = null;
    selectionEnd = null;
    selectionBounds = null;
  }

  private Stroke copyStroke(Stroke source, float dx, float dy) {
    Stroke copy = new Stroke(source.erasing);
    for (Vector3 point : source.points) {
      copy.points.add(new Vector3(point.x + dx, point.y + dy, 0));
    }
    return copy;
  }

  private Rectangle2D.Float expandBounds(Rectangle2D.Float bounds, float x, float y) {
    if (bounds == null) {
      return new Rectangle2D.Float(x, y, 0, 0);
    }
    float left = Math.min(bounds.x, x);
    float top = Math.min(bounds.y, y);
    float right = Math.max(bounds.x + bounds.width, x);
    float bottom = Math.max(bounds.y + bounds.height, y);
    bounds.setFrame(left, top, right - left, bottom - top);
    return bounds;
  }

  private Rectangle2D.Float copyBounds(Rectangle2D.Float bounds) {
    return new Rectangle2D.Float(bounds.x, bounds.y, bounds.width, bounds.height);
  }

  private void drawSelection() {
    Rectangle2D.Float bounds = selectionBounds;
    if (selectingRegion && selectionStart != null && selectionEnd != null) {
      bounds = new Rectangle2D.Float(
          (float) Math.min(selectionStart.x, selectionEnd.x),
          (float) Math.min(selectionStart.y, selectionEnd.y),
          (float) Math.abs(selectionEnd.x - selectionStart.x),
          (float) Math.abs(selectionEnd.y - selectionStart.y));
    }
    if (bounds == null) {
      return;
    }

    screen.noFill();
    screen.stroke(0xFF168A76);
    screen.strokeWeight(1);
    drawDashedLine(bounds.x, bounds.y, bounds.x + bounds.width, bounds.y);
    drawDashedLine(bounds.x + bounds.width, bounds.y,
        bounds.x + bounds.width, bounds.y + bounds.height);
    drawDashedLine(bounds.x + bounds.width, bounds.y + bounds.height,
        bounds.x, bounds.y + bounds.height);
    drawDashedLine(bounds.x, bounds.y + bounds.height, bounds.x, bounds.y);
    screen.noStroke();
  }

  private void drawDashedLine(float x1, float y1, float x2, float y2) {
    float length = (float) Math.hypot(x2 - x1, y2 - y1);
    float dx = (x2 - x1) / Math.max(length, 1);
    float dy = (y2 - y1) / Math.max(length, 1);
    for (float distance = 0; distance < length; distance += 8) {
      float end = Math.min(distance + 4, length);
      screen.line(x1 + dx * distance, y1 + dy * distance, x1 + dx * end, y1 + dy * end);
    }
  }

  private void drawPageControls() {
    int controlsY = screen.height - PAGE_CONTROLS_Y_OFFSET;
    drawGhostButton("<", PREVIOUS_X, controlsY, PREVIOUS_WIDTH, PAGE_BUTTON_HEIGHT, "page-control");
    loadStyle("page-number");
    screen.text((currentPageIndex + 1) + " / " + pages.size(),
        PAGE_NUMBER_X + PAGE_NUMBER_WIDTH / 2f, controlsY + PAGE_BUTTON_HEIGHT / 2f);
    drawGhostButton(">", NEXT_X, controlsY, NEXT_WIDTH, PAGE_BUTTON_HEIGHT, "page-control");
    drawGhostButton("Delete", DELETE_X, controlsY, PAGE_ACTION_WIDTH, PAGE_BUTTON_HEIGHT, "page-delete");
    drawGhostButton("Add", ADD_X, controlsY, PAGE_ACTION_WIDTH, PAGE_BUTTON_HEIGHT, "page-add");
  }

  private void addButtonStyles(String name, int background, int hoverBackground, int textColor) {
    stylesheet.set("btn-" + name + "-bg", new JSONObject()
        .set("bg", background)
        .set("borderRadius", 6f));
    stylesheet.set("btn-" + name + "-bg.hover", new JSONObject()
        .set("bg", hoverBackground));
    stylesheet.set("btn-" + name + "-label", new JSONObject()
        .set("bg", textColor)
        .set("txtAlignX", Screen.CENTER)
        .set("txtAlignY", Screen.CENTER));
    stylesheet.set("btn-" + name + "-label.hover", new JSONObject()
        .set("bg", textColor));
  }

  private interface GraphCanvas {
    void line(float x1, float y1, float x2, float y2, int color, float weight);

    void text(String text, float x, float y, int color, int alignX, int alignY);
  }

  private static final int ALIGN_START = 0;
  private static final int ALIGN_MIDDLE = 1;
  private static final int ALIGN_END = 2;

  private void paintGraph(GraphCanvas canvas, float width, float top, float height) {
    final int originX = Math.round(width / 2f);
    final int originY = Math.round(top + (height - top) / 2f);

    final int minX = -(originX / GRAPH_SPACING);
    final int maxX = (int) ((width - originX) / GRAPH_SPACING);
    final int minY = -(int) ((originY - top) / GRAPH_SPACING);
    final int maxY = (int) ((height - originY) / GRAPH_SPACING);

    for (int k = minX; k <= maxX; k++) {
      if (k != 0) {
        float x = originX + k * GRAPH_SPACING;
        canvas.line(x, top, x, height, k % GRAPH_MAJOR_EVERY == 0 ? GRAPH_MAJOR_COLOR : GRAPH_MINOR_COLOR, 1);
      }
    }
    for (int k = minY; k <= maxY; k++) {
      if (k != 0) {
        float y = originY + k * GRAPH_SPACING;
        canvas.line(0, y, width, y, k % GRAPH_MAJOR_EVERY == 0 ? GRAPH_MAJOR_COLOR : GRAPH_MINOR_COLOR, 1);
      }
    }

    final float arrowTipX = width - 2;
    final float arrowTipY = top + 2;
    canvas.line(0, originY, arrowTipX, originY, GRAPH_AXIS_COLOR, 2);
    canvas.line(originX, height, originX, arrowTipY, GRAPH_AXIS_COLOR, 2);
    canvas.line(arrowTipX, originY, arrowTipX - GRAPH_ARROW_SIZE, originY - GRAPH_ARROW_SIZE / 2f, GRAPH_AXIS_COLOR, 2);
    canvas.line(arrowTipX, originY, arrowTipX - GRAPH_ARROW_SIZE, originY + GRAPH_ARROW_SIZE / 2f, GRAPH_AXIS_COLOR, 2);
    canvas.line(originX, arrowTipY, originX - GRAPH_ARROW_SIZE / 2f, arrowTipY + GRAPH_ARROW_SIZE, GRAPH_AXIS_COLOR, 2);
    canvas.line(originX, arrowTipY, originX + GRAPH_ARROW_SIZE / 2f, arrowTipY + GRAPH_ARROW_SIZE, GRAPH_AXIS_COLOR, 2);

    for (int k = minX; k <= maxX; k++) {
      if (k == 0) {
        continue;
      }
      float x = originX + k * GRAPH_SPACING;
      canvas.line(x, originY - GRAPH_TICK, x, originY + GRAPH_TICK, GRAPH_AXIS_COLOR, 1);
      if (k % GRAPH_LABEL_INTERVAL == 0 && x > 14 && x < width - 24) {
        canvas.text(Integer.toString(k), x, originY + GRAPH_TICK + 3, GRAPH_LABEL_COLOR, ALIGN_MIDDLE, ALIGN_START);
      }
    }
    for (int k = minY; k <= maxY; k++) {
      if (k == 0) {
        continue;
      }
      float y = originY + k * GRAPH_SPACING;
      canvas.line(originX - GRAPH_TICK, y, originX + GRAPH_TICK, y, GRAPH_AXIS_COLOR, 1);
      if (k % GRAPH_LABEL_INTERVAL == 0 && y > top + 24 && y < height - 10) {
        canvas.text(Integer.toString(-k), originX - GRAPH_TICK - 4, y, GRAPH_LABEL_COLOR, ALIGN_END, ALIGN_MIDDLE);
      }
    }
    canvas.text("0", originX - GRAPH_TICK - 4, originY + GRAPH_TICK + 3, GRAPH_LABEL_COLOR, ALIGN_END, ALIGN_START);
    canvas.text("x", width - 8, originY - 8, GRAPH_LABEL_COLOR, ALIGN_END, ALIGN_END);
    canvas.text("y", originX + 10, top + 6, GRAPH_LABEL_COLOR, ALIGN_START, ALIGN_START);
  }

  private void drawGraph() {
    if (graphLayer == null || graphLayer.width != screen.width || graphLayer.height != screen.height) {
      graphLayer = screen.createGraphics(screen.width, screen.height);
      graphLayer.beginDraw();
      graphLayer.clear();
      paintGraph(new ProcessingGraphCanvas(graphLayer), screen.width, Math.min(TOOLBAR_HEIGHT, screen.height),
          screen.height);
      graphLayer.endDraw();
    }
    screen.image(graphLayer, 0, 0);
  }

  /**
   * The curve is cached per page and retraced only when the window size changes.
   */
  private void drawGraphCurve(Page page) {
    if (page.graph == null) {
      return;
    }
    if (page.curveLayer == null || page.curveLayer.width != screen.width
        || page.curveLayer.height != screen.height) {
      page.curveLayer = screen.createGraphics(screen.width, screen.height);
      page.curveLayer.beginDraw();
      page.curveLayer.clear();
      GraphRenderer.drawCurve(page.curveLayer, page.graph, GRAPH_VIEW, TOOLBAR_HEIGHT);
      page.curveLayer.endDraw();
    }
    screen.image(page.curveLayer, 0, 0);
  }

  private void drawGraphError(Page page) {
    if (page.graphError == null) {
      return;
    }
    screen.noStroke();
    screen.fill(0xFFDC4C4C);
    screen.rect(0, TOOLBAR_HEIGHT, screen.width, 28);
    screen.fill(0xFFFFFFFF);
    screen.textSize(13);
    screen.textAlign(Screen.LEFT, Screen.CENTER);
    screen.text(page.graphError, 12, TOOLBAR_HEIGHT + 14);
  }

  private static final class ProcessingGraphCanvas implements GraphCanvas {
    private final PGraphics g;

    private ProcessingGraphCanvas(PGraphics g) {
      this.g = g;
    }

    @Override
    public void line(float x1, float y1, float x2, float y2, int color, float weight) {
      g.stroke(color);
      g.strokeWeight(weight);
      g.line(x1, y1, x2, y2);
    }

    @Override
    public void text(String text, float x, float y, int color, int alignX, int alignY) {
      g.noStroke();
      g.fill(color);
      g.textSize(GRAPH_LABEL_SIZE);
      g.textAlign(alignX == ALIGN_START ? Screen.LEFT : alignX == ALIGN_END ? Screen.RIGHT : Screen.CENTER,
          alignY == ALIGN_START ? Screen.TOP : alignY == ALIGN_END ? Screen.BOTTOM : Screen.CENTER);
      g.text(text, x, y);
    }
  }

  private static final class Graphics2DGraphCanvas implements GraphCanvas {
    private final Graphics2D g;
    private final java.awt.Font font = new java.awt.Font("SansSerif", java.awt.Font.PLAIN, GRAPH_LABEL_SIZE);

    private Graphics2DGraphCanvas(Graphics2D g) {
      this.g = g;
      g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    }

    @Override
    public void line(float x1, float y1, float x2, float y2, int color, float weight) {
      g.setColor(new Color(color, true));
      g.setStroke(new BasicStroke(weight, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
      g.draw(new Line2D.Float(x1, y1, x2, y2));
    }

    @Override
    public void text(String text, float x, float y, int color, int alignX, int alignY) {
      g.setColor(new Color(color, true));
      g.setFont(font);
      FontMetrics metrics = g.getFontMetrics();
      float left = alignX == ALIGN_START ? x
          : alignX == ALIGN_END ? x - metrics.stringWidth(text)
              : x - metrics.stringWidth(text) / 2f;
      float baseline = alignY == ALIGN_START ? y + metrics.getAscent()
          : alignY == ALIGN_END ? y - metrics.getDescent()
              : y + (metrics.getAscent() - metrics.getDescent()) / 2f;
      g.drawString(text, left, baseline);
    }
  }

  public static class Stroke {
    public final boolean erasing;
    public final List<Vector3> points = new ArrayList<>();

    private Stroke(boolean erasing) {
      this.erasing = erasing;
    }
  }

  public static class Page {
    public final List<Stroke> strokes = new ArrayList<>();
    public final PImage background;
    public PGraphics annotations;
    public boolean annotationsDirty = true;
    public boolean graphMode;
    public Graph graph;
    public String graphError;
    public PGraphics curveLayer;

    private Page() {
      this(null);
    }

    private Page(PImage background) {
      this.background = background;
    }

    public void display(Graph graph) {
      this.graph = graph;
      this.graphError = null;
      this.curveLayer = null;
      this.graphMode = true;
    }

    public void error(String msg) {
      this.graph = null;
      this.graphError = msg;
      this.curveLayer = null;
      this.graphMode = true;
    }
  }

  private static class HistoryState {
    private final List<Page> pages;
    private final int currentPageIndex;

    private HistoryState(List<Page> pages, int currentPageIndex) {
      this.pages = pages;
      this.currentPageIndex = currentPageIndex;
    }
  }

}