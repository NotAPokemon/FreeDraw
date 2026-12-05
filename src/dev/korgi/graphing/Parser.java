package dev.korgi.graphing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import dev.korgi.json.JSONObject;

public class Parser {

  private static final Map<String, invisible> cache = new HashMap<>();

  public static final Map<String, Function<Double, Double>> functions = new HashMap<>();

  static {
    functions.put("\\sin", Math::sin);
    functions.put("\\cos", Math::cos);
    functions.put("\\tan", Math::tan);
    functions.put("\\csc", (x) -> (1 / Math.sin(x)));
    functions.put("\\sec", (x) -> (1 / Math.cos(x)));
    functions.put("\\cot", (x) -> (1 / Math.tan(x)));
    functions.put("\\arcsin", Math::asin);
    functions.put("\\arccos", Math::acos);
    functions.put("\\arctan", Math::atan);
    functions.put("\\arccsc", (x) -> Math.asin(1 / x));
    functions.put("\\arcsec", (x) -> Math.acos(1 / x));
    functions.put("\\arccot", (x) -> Math.atan(1 / x));
    functions.put("\\ln", Math::log);
    functions.put("\\log", Math::log10);
    functions.put("\\sqrt", Math::sqrt);
  }

  private static final Map<String, String> spell_check = new HashMap<>();

  static {
    spell_check.put("(os", "cos");
  }

  private char[] equation;
  private char var1 = 'x';
  private char var2 = 'y';
  private JSONObject tree;
  private List<Integer> lookBack = new ArrayList<>();

  public Parser(String equation) {
    if (equation == null || equation.isBlank()) {
      throw new IllegalArgumentException("Enter an equation to graph");
    }
    equation = strOfLaTeX(equation);
    this.equation = equation.toCharArray();
    clean();
    postclean();
    parse();
  }

  private String strOfLaTeX(String str) {
    str = str.toLowerCase();
    for (String s : spell_check.keySet()) {
      str = str.replace(s, spell_check.get(s));
    }
    str = replace("\\frac{$}{$}", "($1)/($2)", str);
    str = str.replace("\\backslash", "\\");
    str = str.replace("\\partial", "2");
    str = str.replace(" ", "");
    str = str.replace("π", "(" + String.valueOf(Math.PI) + ")");
    str = str.replace("PI", "(" + String.valueOf(Math.PI) + ")");
    str = str.replace("pi", "(" + String.valueOf(Math.PI) + ")");
    str = str.replace("\\cdot", "*");
    for (String s : functions.keySet()) {
      String cs = s.replace("\\", "");
      str = str.replace(s, cs);
      str = str.replace(cs, s);
    }
    return str;
  }

  private String replace(String finder, String replace, String str) {
    String[] parts = finder.split("\\$", -1);
    String[] values = new String[parts.length - 1];

    int i1 = str.lastIndexOf(parts[0]);
    if (i1 == -1) {
      System.out.println(finder + " replacer could not find a valid instance");
      return str;
    }
    String view = str.substring(i1);

    int i = 0;
    int lastI = 0;
    int lastLen = parts[0].length();
    for (String s : parts) {
      if (i == 0) {
        i++;
        continue;
      }
      String secondary_veiw = view.substring(lastI + lastLen);
      int currentI = secondary_veiw.indexOf(s);
      values[i - 1] = secondary_veiw.substring(0, currentI);
      lastI = currentI + lastI + lastLen;
      lastLen = s.length();
      i++;
    }

    String substr = view.substring(lastI + parts[parts.length - 1].length(), view.length());

    String convert = replace;

    i = 0;
    for (String s : values) {
      convert = convert.replace("$" + (i + 1), s);
      i++;
    }

    str = str.substring(0, i1) + convert + substr;

    boolean avil = true;
    for (String s : parts) {
      if (!str.contains(s)) {
        avil = false;
      }
    }
    if (avil) {
      return replace(finder, replace, str);
    }
    return str;
  }

  private int skipFN(int i) {
    int end = i + 1;
    while (end < equation.length && Character.isLetter(equation[end])) {
      end++;
    }
    return end - 1;
  }

  private void clean() {
    List<Character> vars = new ArrayList<>();
    boolean hasEquals = false;

    for (int i = 0; i < equation.length; i++) {
      char c = equation[i];
      if (c == '{') {
        equation[i] = '(';
        continue;
      }
      if (c == '}') {
        equation[i] = ')';
        continue;
      }

      if (c == '=') {
        hasEquals = true;
        continue;
      }

      if (c == '\\') {
        i = skipFN(i);
        continue;
      }

      if (c == '_') {
        equation[i] = '*';
        continue;
      }

      if (c == 'e') {
        lookBack.add(i);
        continue;
      }

      if (!Character.isLetter(c) || isExponentMarker(i) || vars.contains(c)) {
        continue;
      }
      if (vars.size() < 2) {
        vars.add(c);
      } else if (c == 'z' || c == 'Z') {
        equation[i] = '2';
      }
    }

    if (!hasEquals) {
      if (vars.size() >= 2) {
        throw new IllegalArgumentException("Implicit equations must be set equal to something to graph");
      }
      char[] prefixed = new char[equation.length + 2];
      prefixed[0] = 'y';
      prefixed[1] = '=';
      System.arraycopy(equation, 0, prefixed, 2, equation.length);
      equation = prefixed;
      if (!vars.contains('y')) {
        vars.add('y');
      }
    }

    if (vars.contains('x')) {
      var1 = 'x';
      var2 = otherThan(vars, 'x', 'y');
    } else if (vars.contains('y')) {
      var2 = 'y';
      var1 = otherThan(vars, 'y', 'x');
    } else {
      var1 = vars.size() > 0 ? vars.get(0) : 'x';
      var2 = vars.size() > 1 ? vars.get(1) : 'y';
    }
  }

  private void postclean() {
    String str = new String(equation);
    for (Integer i : lookBack) {
      str = str.substring(0, i) + "(" + String.valueOf(Math.E) + ")" + str.substring(i + 1);
    }
    equation = str.toCharArray();
  }

  private static char otherThan(List<Character> vars, char exclude, char fallback) {
    for (char c : vars) {
      if (c != exclude) {
        return c;
      }
    }
    return fallback;
  }

  private boolean isExponentMarker(int i) {
    char c = equation[i];
    if ((c != 'e' && c != 'E') || i == 0) {
      return false;
    }
    char prev = equation[i - 1];
    if (!Character.isDigit(prev) && prev != '.') {
      return false;
    }
    int next = i + 1;
    if (next < equation.length && (equation[next] == '+' || equation[next] == '-')) {
      next++;
    }
    return next < equation.length && Character.isDigit(equation[next]);
  }

  private void parse() {
    String e = new String(equation);
    TypeParser.store(var1, var2);
    tree = TypeParser.EQ.parse(e);
  }

  public invisible load() {
    String key = new String(equation);
    invisible i = cache.get(key);
    if (i != null) {
      return i;
    }
    i = trace();
    cache.put(key, i);
    return i;
  }

  private invisible trace() {
    return new invisible(new String(equation), var1, var2, tree);
  }

  static class invisible {

    final String key;
    final char horizontal;
    final char vertical;
    final JSONObject tree;

    invisible(String key, char horizontal, char vertical, JSONObject tree) {
      this.key = key;
      this.horizontal = horizontal;
      this.vertical = vertical;
      this.tree = tree;
    }
  }

}