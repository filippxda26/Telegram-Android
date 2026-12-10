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
