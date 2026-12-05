package dev.korgi.graphing;

import java.util.function.Function;

import dev.korgi.json.JSONObject;

final class Compiler {

  @FunctionalInterface
  interface Fn {
    double apply(double h, double v);
  }

  private Compiler() {
  }

  static Fn compileEquation(JSONObject equation, char h, char v) {
    Fn left = compile(child(equation, "left"), h, v);
    Fn right = compile(child(equation, "right"), h, v);
    return (x, y) -> left.apply(x, y) - right.apply(x, y);
  }

  private static Fn compile(JSONObject node, char h, char v) {
    String kind = node.getString("kind");
    switch (kind) {
      case "NUMBER": {
        double value = number(node, "value");
        return (x, y) -> value;
      }
      case "VARIABLE": {
        char name = node.getString("name").charAt(0);
        if (name == h) {
          return (x, y) -> x;
        }
        if (name == v) {
          return (x, y) -> y;
        }
        throw new IllegalArgumentException("Unknown variable '" + name + "'");
      }
      case "UNARY": {
        Fn operand = compile(child(node, "operand"), h, v);
        switch (node.getString("operator")) {
          case "+":
            return operand;
          case "-":
            return (x, y) -> -operand.apply(x, y);
          default:
            throw new IllegalArgumentException("Unsupported unary operator");
        }
      }
      case "BINARY": {
        Fn l = compile(child(node, "left"), h, v);
        Fn r = compile(child(node, "right"), h, v);
        switch (node.getString("operator")) {
          case "+":
            return (x, y) -> l.apply(x, y) + r.apply(x, y);
          case "-":
            return (x, y) -> l.apply(x, y) - r.apply(x, y);
          case "*":
            return (x, y) -> l.apply(x, y) * r.apply(x, y);
          case "/":
            return (x, y) -> l.apply(x, y) / r.apply(x, y);
          case "^":
            return (x, y) -> Math.pow(l.apply(x, y), r.apply(x, y));
          default:
            throw new IllegalArgumentException("Unsupported operator");
        }
      }

      case "FUNCTION": {
        Fn inside = compile(child(node, "internal"), h, v);
        String name = node.getString("name");
        Function<Double, Double> fn = Parser.functions.get(name);
        return (x, y) -> fn.apply(inside.apply(x, y));
      }
      default:
        throw new IllegalArgumentException("Unsupported expression kind '" + kind + "'");
    }
  }

  private static JSONObject child(JSONObject node, String key) {
    return node.getJSONObject(key);
  }

  private static double number(JSONObject node, String key) {
    return node.getDouble(key);
  }
}
