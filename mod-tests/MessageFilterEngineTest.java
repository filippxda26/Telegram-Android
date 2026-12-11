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
        MessageFilterEngine photoRules = new MessageFilterEngine("~молитв\\p{L}*\n~bible\\\\.com", "срочно");
        check(photoRules.matches("Фото\nСильная молитва"));
        check(photoRules.matches("https://bible.com"));
        check(!photoRules.matches("Срочно\nСильная молитва"));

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
