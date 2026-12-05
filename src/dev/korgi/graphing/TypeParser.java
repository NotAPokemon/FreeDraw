package dev.korgi.graphing;

import java.util.function.Function;

import dev.korgi.json.JSONIgnore;
import dev.korgi.json.JSONObject;

enum TypeParser {
  EQ(TypeParser::parse_entry),
  EXPR(TypeParser::expr);

  @JSONIgnore
  private final Function<String, JSONObject> handler;
  @JSONIgnore
  private static char var1;
  @JSONIgnore
  private static char var2;

  private TypeParser(Function<String, JSONObject> handler) {
    this.handler = handler;
  }

  public JSONObject parse(String str) {
    if (str == null) {
      throw new IllegalArgumentException("Expression cannot be null");
    }
    return handler.apply(str);
  }

  private static JSONObject parse_entry(String str) {
    int equalsIndex = str.indexOf('=');
    if (equalsIndex < 0 || equalsIndex != str.lastIndexOf('=')) {
      throw new IllegalArgumentException("Equation must contain exactly one '='");
    }

    String left = str.substring(0, equalsIndex).trim();
    String right = str.substring(equalsIndex + 1).trim();
    if (left.isEmpty() || right.isEmpty()) {
      throw new IllegalArgumentException("Both sides of the equation must contain an expression");
    }

    JSONObject obj = new JSONObject();
    obj.set("type", TypeParser.EQ.name());
    obj.set("left", TypeParser.EXPR.parse(left));
    obj.set("right", TypeParser.EXPR.parse(right));
    return obj;
  }

  static void store(char var1, char var2) {
    TypeParser.var1 = var1;
    TypeParser.var2 = var2;
  }

  private static JSONObject expr(String str) {
    return new ExpressionParser(str).parse();
  }

  private static JSONObject number(double value) {
    return expression("NUMBER").set("value", value);
  }

  private static JSONObject variable(char name) {
    return expression("VARIABLE").set("name", Character.toString(name));
  }

  private static JSONObject unary(String operator, JSONObject operand) {
    return expression("UNARY").set("operator", operator).set("operand", operand);
  }

  private static JSONObject binary(String operator, JSONObject left, JSONObject right) {
    return expression("BINARY")
        .set("operator", operator)
        .set("left", left)
        .set("right", right);
  }

  private static JSONObject expression(String kind) {
    return new JSONObject().set("type", TypeParser.EXPR.name()).set("kind", kind);
  }

  private static JSONObject function(String name, JSONObject child) {
    return expression("FUNCTION").set("name", name).set("internal", child);
  }

  private static final class ExpressionParser {
    private final String input;
    private int position;

    private ExpressionParser(String input) {
      this.input = input;
    }

    private JSONObject parse() {
      JSONObject result = parseAdditive();
      skipWhitespace();
      if (position != input.length()) {
        throw error("Unexpected character '" + input.charAt(position) + "'");
      }
      return result;
    }

    private JSONObject parseAdditive() {
      JSONObject result = parseMultiplicative();
      while (true) {
        if (consume('+')) {
          result = binary("+", result, parseMultiplicative());
        } else if (consume('-')) {
          result = binary("-", result, parseMultiplicative());
        } else {
          return result;
        }
      }
    }

    private JSONObject parseMultiplicative() {
      JSONObject result = parseUnary();
      while (true) {
        if (consume('*')) {
          result = binary("*", result, parseUnary());
        } else if (consume('/')) {
          result = binary("/", result, parseUnary());
        } else if (startsPrimary()) {
          if (isNumber(result) && startsNumber()) {
            throw error("Missing operator between number literals");
          }
          result = binary("*", result, parseUnary());
        } else {
          return result;
        }
      }
    }

    private JSONObject parseUnary() {
      if (consume('+')) {
        return unary("+", parseUnary());
      }
      if (consume('-')) {
        return unary("-", parseUnary());
      }
      return parsePower();
    }

    private JSONObject parsePower() {
      JSONObject base = parsePrimary();
      if (consume('^')) {
        return binary("^", base, parseUnary());
      }
      return base;
    }

    private JSONObject parsePrimary() {
      skipWhitespace();
      if (consume('(')) {
        JSONObject nested = parseAdditive();
        if (!consume(')')) {
          throw error("Expected ')'");
        }
        return nested;
      }

      if (position < input.length()
          && (Character.isDigit(input.charAt(position)) || input.charAt(position) == '.')) {
        return parseNumber();
      }

      if (position < input.length() && Character.isLetter(input.charAt(position))) {
        char name = input.charAt(position++);
        if (name != var1 && name != var2) {
          throw error("Unknown variable '" + name + "'");
        }
        return variable(name);
      }

      if (position < input.length() && input.charAt(position) == '\\') {
        int end = position + 1;
        while (end < input.length() && Character.isLetter(input.charAt(end))) {
          end++;
        }
        String name = input.substring(position, end);
        if (!Parser.functions.containsKey(name)) {
          Grapher.error("Unknown function " + name);
        }
        position = end;
        return function(name, parsePrimary());
      }

      if (position >= input.length()) {
        throw error("Expected a number, variable, or '('");
      }
      throw error("Expected a number, variable, or '(' but found '" + input.charAt(position) + "'");
    }

    private JSONObject parseNumber() {
      int start = position;
      boolean hasDigits = false;
      while (position < input.length() && Character.isDigit(input.charAt(position))) {
        position++;
        hasDigits = true;
      }
      if (position < input.length() && input.charAt(position) == '.') {
        position++;
        while (position < input.length() && Character.isDigit(input.charAt(position))) {
          position++;
          hasDigits = true;
        }
      }
      if (!hasDigits) {
        throw error("Invalid number");
      }

      if (position < input.length()
          && (input.charAt(position) == 'e' || input.charAt(position) == 'E')) {
        int exponentStart = position++;
        if (position < input.length() && (input.charAt(position) == '+' || input.charAt(position) == '-')) {
          position++;
        }
        int exponentDigits = position;
        while (position < input.length() && Character.isDigit(input.charAt(position))) {
          position++;
        }
        if (exponentDigits == position) {
          position = exponentStart;
        }
      }

      try {
        double value = Double.parseDouble(input.substring(start, position));
        if (!Double.isFinite(value)) {
          throw error("Number must be finite");
        }
        return number(value);
      } catch (NumberFormatException exception) {
        throw error("Invalid number");
      }
    }

    private boolean startsPrimary() {
      skipWhitespace();
      if (position >= input.length()) {
        return false;
      }
      char next = input.charAt(position);
      return next == '(' || Character.isLetter(next) || Character.isDigit(next) || next == '.' || next == '\\';
    }

    private boolean startsNumber() {
      skipWhitespace();
      return position < input.length()
          && (Character.isDigit(input.charAt(position)) || input.charAt(position) == '.');
    }

    private boolean isNumber(JSONObject node) {
      return "NUMBER".equals(node.getString("kind"));
    }

    private boolean consume(char expected) {
      skipWhitespace();
      if (position < input.length() && input.charAt(position) == expected) {
        position++;
        return true;
      }
      return false;
    }

    private void skipWhitespace() {
      while (position < input.length() && Character.isWhitespace(input.charAt(position))) {
        position++;
      }
    }

    private IllegalArgumentException error(String message) {
      return new IllegalArgumentException(message + " at position " + position + " in '" + input + "'");
    }
  }
}
