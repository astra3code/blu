package site.astrapanel.blu;

import java.util.*;
import java.util.regex.*;

final class TimedText {
  private static final Pattern STAMP =
      Pattern.compile("\\[(\\d{1,4}):([0-5]\\d)(?:[.:](\\d{1,3}))?\\]");
  private static final Pattern OFFSET = Pattern.compile("(?i)\\[offset:([+-]?\\d{1,6})\\]");
  final int at;
  final String text;

  TimedText(int at, String text) {
    this.at = at;
    this.text = text;
  }

  static List<TimedText> parse(String source) {
    List<TimedText> result = new ArrayList<>();
    Matcher off = OFFSET.matcher(source);
    int offset = off.find() ? Integer.parseInt(off.group(1)) : 0;
    for (String line : source.split("\n")) {
      Matcher stamp = STAMP.matcher(line);
      String words =
          stamp
              .replaceAll("")
              .replaceAll("<\\d+:\\d+(?:[.]\\d+)?>", "")
              .replace("\uFEFF", "")
              .trim();
      if (words.isEmpty()) continue;
      stamp.reset();
      while (stamp.find() && result.size() < 3000) {
        String fraction = stamp.group(3);
        int ms = fraction == null ? 0 : Integer.parseInt((fraction + "000").substring(0, 3));
        int raw =
            Integer.parseInt(stamp.group(1)) * 60000 + Integer.parseInt(stamp.group(2)) * 1000 + ms;
        result.add(new TimedText(Math.max(0, raw - offset), words));
      }
    }
    result.sort(Comparator.comparingInt(l -> l.at));
    return result;
  }

  static int active(List<TimedText> lines, int position) {
    int l = 0, h = lines.size();
    while (l < h) {
      int mid = (l + h) >>> 1;
      if (lines.get(mid).at <= position) l = mid + 1;
      else h = mid;
    }
    return l - 1;
  }
}
