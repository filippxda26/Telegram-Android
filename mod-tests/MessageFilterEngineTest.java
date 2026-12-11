import org.telegram.messenger.messagefilter.MessageFilterEngine;

public final class MessageFilterEngineTest {
    public static void main(String[] args) {
        MessageFilterEngine rules = new MessageFilterEngine("Бог\nСвященное Писание\nGod\n~^chapter [0-9]+$", "история\n~^quote:");
        check(rules.matches("Сказал: БОГ!"));
        check(rules.matches("«СВЯЩЕННОЕ ПИСАНИЕ»"));
        check(rules.matches("God."));
        check(rules.matches("CHAPTER 25"));
        check(!rules.matches("богатый"));
        check(!rules.matches("сверхбог"));
        check(!rules.matches("Godmother"));
        check(!rules.matches("x_God"));
        check(!rules.matches("God\u0301"));
        check(!rules.matches("история о Боге. Бог."));
        check(!rules.matches("Quote: God"));
        check(!rules.matches("chapter xx"));
        check(!new MessageFilterEngine("", "").matches("Бог"));
        check(new MessageFilterEngine("C++", "").matches("(c++)"));
        check(new MessageFilterEngine("amén", "").matches("AME\u0301N"));

        // Notification text uses the same rules and exception precedence as the chat.
        MessageFilterEngine notificationRules = new MessageFilterEngine("Библия\n~благословен.*", "срочно\nпозвони");
        check(notificationRules.matches("БИБЛИЯ"));
        check(notificationRules.matches("Благословенного утра"));
        check(!notificationRules.matches("Доброе утро!"));
        check(!notificationRules.matches("Срочно, позвони! Библия"));
        check(!notificationRules.matches(null));
        check(notificationRules.matchesException("Срочно, позвони! Библия"));
        check(!notificationRules.matchesException("БИБЛИЯ"));
        check(!notificationRules.matchesException(null));
        MessageFilterEngine photoRules = new MessageFilterEngine("~молитв\\p{L}*\n~bible\\.com", "срочно");
        check(photoRules.matches("Фото\nСильная молитва"));
        check(photoRules.matches("https://bible.com"));
        check(!photoRules.matches("Срочно\nСильная молитва"));

        // Mixed personal messages retain only the permitted sentences.
        MessageFilterEngine mixed = new MessageFilterEngine("Бог\n~библи[яиюе]", "срочно");
        check(mixed.visibleText("Доброе утро, сынок ❤️😘\nНемного из Библии прислала тебе. Сейчас сама читаю.")
                .equals("Доброе утро, сынок ❤️😘\nСейчас сама читаю."));
        check(mixed.visibleText("Доброе утро, сынок 🙏❤️😘 Немного из Библии прислала тебе. Сейчас сама читаю.")
                .equals("Доброе утро, сынок 🙏❤️😘 Сейчас сама читаю."));
        // A matched clause must not hide an unrelated invitation in the same sentence.
        check(mixed.visibleText("Бог тебя хранит, но если серьёзно — у бабушки день рождения в субботу, приезжай!")
                .equals("Но если серьёзно — у бабушки день рождения в субботу, приезжай!"));
        check(mixed.visibleText("Бог тебя хранит, но приезжай....").equals("Но приезжай...."));
        check(mixed.visibleText("Бог тебя хранит, НО приезжай!").equals("НО приезжай!"));
        check(mixed.visibleText("Приезжай, но Бог тебя хранит.").equals("Приезжай"));
        check(mixed.visibleText("Бог, но Библия").isEmpty());
        check(mixed.visibleText("Бог, но приезжай, а потом позвони.").equals("Но приезжай, а потом позвони."));
        check(mixed.visibleText("Приезжай, но не опаздывай!").equals("Приезжай, но не опаздывай!"));
        check(mixed.visibleText("Срочно, Бог тебя хранит, но приезжай!").equals("Срочно, Бог тебя хранит, но приезжай!"));
        check(new MessageFilterEngine("~Бог, но", "").visibleText("Бог, но приезжай!").isEmpty());
        check(mixed.visibleText("привет, но Бог.").equals("привет"));
        check(mixed.visibleText("доброе утро....").equals("доброе утро...."));
        check(mixed.visibleText("Бог тебя хранит, но приезжай! 🙏❤️").equals("Но приезжай! 🙏❤️"));
        check(mixed.visibleText("Бог").isEmpty());
        check(mixed.visibleText("Бог. Привет!").equals("Привет!"));
        check(mixed.visibleText("Привет!").equals("Привет!"));
        check(mixed.visibleText("Срочно, Бог. Позвони!").equals("Срочно, Бог. Позвони!"));
        check(mixed.visibleText(null) == null);
        check(new MessageFilterEngine("~Бог\\s+велик", "").visibleText("Бог\nвелик").isEmpty());

        boolean invalid = false;
        try {
            new MessageFilterEngine("~(", "");
        } catch (IllegalArgumentException ex) {
            invalid = true;
        }
        check(invalid);
    }

    private static void check(boolean passed) {
        if (!passed) {
            throw new AssertionError();
        }
    }
}
