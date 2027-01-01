package kreiat.dispatch.core;

import java.util.*;

public final class Words {

    public enum Role {
        ENGINE, ENGINE_CAR, ENGINE_STOP, LIGHT, LIGHT_REAR, HORN, COUPLER, COUPLER_REAR, CLEANER
    }

    private Words() {}

    private static final List<String> ENGINE = List.of("двигатель", "двигателя", "двигатели", "двигун", "двигуна",
            "двигуни", "мотор", "мотора", "дизель", "дизеля", "дизелі", "стартер", "зажигание", "зажигания",
            "запалювання", "запалення", "запуск", "завести", "engine", "motor", "diesel", "starter", "ignition",
            "ignite");
    private static final List<String> LIGHT = List.of("свет", "света", "світло", "світла", "фара", "фары", "фари",
            "фонарь", "фонари", "прожектор", "прожектора", "прожекторы", "освещение", "освітлення", "подсветка",
            "лампа", "лампы", "лампи", "light", "lights", "lighting", "headlight", "headlights", "headlamp", "lamp",
            "beam", "spotlight", "floodlight", "floodlights", "taillight", "taillights", "taillamp", "backlight");
    private static final List<String> HORN = List.of("гудок", "гудка", "свисток", "тифон", "клаксон", "сирена", "horn",
            "airhorn", "whistle", "siren", "hooter", "klaxon");
    private static final List<String> ENGINE_EXACT = List.of("старт", "пуск", "start", "startup", "crank");
    private static final List<String> HORN_EXACT = List.of("honk", "toot");
    private static final List<String> CLUTCH = List.of("сцеплен", "счеплен", "зчеплен", "clutch");
    private static final List<String> COUPLER = List.of("сцепк", "счепк", "сцепщ", "зчепк", "зчіпк", "зцепк", "зціпк",
            "расцеп", "розцеп", "росцеп", "рассцеп", "розчеп", "розчіп", "расчеп", "отцеп", "отчеп", "відчеп", "відцеп",
            "прицеп", "причеп", "автосцеп", "автозчеп", "вагон", "кулак", "coupl", "uncoupl", "decoupl", "knuckle",
            "wagon", "hook", "unhook", "hitch", "unhitch", "attach", "detach");
    private static final List<String> CLEANER = List.of("очист", "снегоочист", "снігоочис", "очис", "отвал", "відвал",
            "ковш", "ківш", "плуг", "бур", "clean", "plow", "plough", "snowpl", "blade", "drill", "sweep", "scraper");
    private static final List<String> FRONT = List.of("перед", "перід", "пепред", "вперед", "впереди", "спереди",
            "спереду", "попереду", "front", "forward", "ahead");
    private static final List<String> REAR = List.of("зад", "назад", "взад", "сзади", "ззаду", "позад", "хвост",
            "хвіст", "rear", "back", "tail", "revers", "behind");
    private static final List<String> OFF = List.of("стоп", "выкл", "викл", "вимк", "вымк", "заглуш", "глуш", "stop",
            "off", "kill", "shut", "halt", "disable");
    private static final List<String> CAR = List.of("тягач", "вагон", "бустер", "booster", "wagon", "car", "tender",
            "slug");
    private static final List<String> ON = List.of("вкл", "увімк", "ввімк", "включ", "toggle", "enable");
    private static final List<String> ON_EXACT = List.of("on", "start");
    private static final List<String> NEVER = List.of("кран", "тормоз", "гальм", "аварий", "аварій", "brake",
            "emergency", "throttle", "reverser");

    public static Role role(String label) {
        List<String> w = new ArrayList<>();
        for (String x : label.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}]+")) {
            if (!x.isEmpty()) w.add(x);
        }
        if (starts(w, NEVER)) return null;
        boolean off = starts(w, OFF) && !starts(w, ON) && Collections.disjoint(w, ON_EXACT);

        for (String x : w) {
            if (engine(x) && starts(w, CAR)) return off ? null : Role.ENGINE_CAR;
        }
        boolean rear = starts(w, REAR), side = rear || starts(w, FRONT);
        if (starts(w, COUPLER) || side && starts(w, CLUTCH)) return rear ? Role.COUPLER_REAR : Role.COUPLER;
        if (starts(w, CLEANER)) return off ? null : Role.CLEANER;
        for (String x : w) {
            if (near(x, LIGHT)) return off ? null : rear ? Role.LIGHT_REAR : Role.LIGHT;
            if (near(x, HORN) || HORN_EXACT.contains(x)) return Role.HORN;
            if (engine(x)) return off ? Role.ENGINE_STOP : Role.ENGINE;
        }
        return null;
    }

    public static String plain(String label) {
        return label.toLowerCase(Locale.ROOT).replace('ё', 'е').strip().replaceAll("\\s+", " ");
    }

    public static List<String> split(String names) {
        return Arrays.stream(names.split("[,;]")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private static boolean engine(String x) {
        return near(x, ENGINE) || ENGINE_EXACT.contains(x);
    }

    private static boolean starts(List<String> words, List<String> stems) {
        for (String x : words) {
            for (String s : stems) {
                if (x.startsWith(s)) return true;
            }
        }
        return false;
    }

    private static boolean near(String x, List<String> words) {
        for (String s : words) {
            if (x.equals(s) || x.length() >= 4 && x.charAt(0) == s.charAt(0)
                    && distance(x, s) <= (Math.min(x.length(), s.length()) >= 8 ? 2 : 1)) {
                return true;
            }
        }
        return false;
    }

    private static int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            for (int j = 0; j <= b.length(); j++) {
                if (i == 0 || j == 0) {
                    d[i][j] = i + j;
                    continue;
                }
                int c = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j], d[i][j - 1]) + 1, d[i - 1][j - 1] + c);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }
}
