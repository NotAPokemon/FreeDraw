package dev.korgi.graphing;

import java.util.HashMap;
import java.util.Map;

import dev.korgi.graphing.Parser.invisible;
import dev.korgi.ui.DrawingBoard.Page;

public class Grapher {

  private static Grapher instance;
  private static final Map<String, Graph> cache = new HashMap<>();
  private final Page page;

  private Grapher(Page page) {
    this.page = page;
  }

  void display(Graph graph) {
    page.display(graph);
  }

  void send_error(String msg) {
    page.error(msg);
  }

  Graph process(invisible i) {
    Graph graph = cache.get(i.key);
    if (graph != null) {
      return graph;
    }
    graph = transform(i);

    cache.put(i.key, graph);
    return graph;
  }

  private static Graph transform(invisible i) {
    Compiler.Fn f = Compiler.compileEquation(i.tree, i.horizontal, i.vertical);
    return new Graph(i.key, i.horizontal, i.vertical, f);
  }

  public static void graph(Page page, Graph[] context, String equation) {
    instance = new Grapher(page);
    try {
      invisible invis = new Parser(equation).load();
      instance.display(instance.process(invis));
    } catch (IllegalArgumentException e) {
      instance.send_error(e.getMessage());
    }
  }

  public static Graph construct_context(String eq) {
    instance = new Grapher(null);
    invisible invis = new Parser(eq).load();
    return instance.process(invis);
  }

  public static void error(String msg) {
    if (instance != null) {
      instance.send_error(msg);
    }
  }

}