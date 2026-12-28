package com.pixelreveal.localization;

import com.pixelreveal.theme.SeasonalThemeId;
import com.pixelreveal.theme.SeasonalThemes;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class LocalizationService {
    private final Map<String, Map<String, String>> bundles = new ConcurrentHashMap<>();

    public LocalizationService() {
        bundles.put("en-US", en());
        bundles.put("pt-BR", pt());
    }

    public List<String> supportedLanguages() {
        return List.of("en-US", "pt-BR");
    }

    public Map<String, String> bundle(String language) {
        return bundles.getOrDefault(language, bundles.get("en-US"));
    }

    public String msg(String language, String key) {
        return bundle(language).getOrDefault(key, bundle("en-US").getOrDefault(key, key));
    }

    /**
     * Theme-aware lookup: tries {@code <theme>.<key>} first (e.g. {@code christmas.quiz.guessAnimal}),
     * then the default key. Unknown / default themes use the classic strings.
     */
    public String msg(String language, String key, String sceneTheme) {
        SeasonalThemeId id = SeasonalThemes.parseOrDefault(sceneTheme);
        if (id != SeasonalThemeId.DEFAULT) {
            String themed = id.wireName() + "." + key;
            String v = bundle(language).get(themed);
            if (v == null) v = bundle("en-US").get(themed);
            if (v != null) return v;
        }
        return msg(language, key);
    }

    public Map<String, Map<String, String>> allDefaults() {
        return Map.copyOf(bundles);
    }

    private Map<String, String> en() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("intro.default", "Let's Play!");
        m.put("outro.default", "Thanks for playing!");
        m.put("quiz.canYouGuess", "Can You Guess It?");
        m.put("quiz.guessCharacter", "Who is this?");
        m.put("quiz.guessAnimal", "Can you guess the animal?");
        m.put("header.playTitle", "GUESS THE ANIMAL!");
        m.put("quiz.whatCouldItBe", "What could it be?");
        m.put("quiz.anyGuesses", "Any guesses?");
        m.put("quiz.anotherClue", "Look closely!");
        m.put("quiz.recognize", "Here's another clue!");
        m.put("quiz.almost", "Almost there!");
        m.put("quiz.lastChance", "Last chance!");
        m.put("quiz.countdown", "3, 2, 1!");
        m.put("badge.level", "LEVEL {0}");
        m.put("quiz.clueLabel", "CLUE {0}");
        m.put("difficulty.easy", "EASY");
        m.put("difficulty.medium", "MEDIUM");
        m.put("difficulty.hard", "HARD");
        m.put("quiz.didYouGetIt", "Did you get it right?");
        m.put("quiz.clue", "Here's another clue!");
        m.put("quiz.checkpoint25", "Are you figuring it out?");
        m.put("quiz.checkpoint50", "Got a guess yet?");
        m.put("quiz.checkpoint75", "Almost there — can you guess?");
        m.put("celebrate.congrats", "Great Job!");
        m.put("celebrate.greatJob", "Great Job!");
        m.put("celebrate.youGotIt", "That's it!");
        m.put("celebrate.amazing", "Awesome!");
        m.put("celebrate.guessCorrectly", "Was that your guess?");
        m.put("celebrate.wellDone", "Well done!");
        m.put("engage.likeIfRight", "Did you get it right?");
        m.put("engage.likeIfGuess", "Like this video if you got it right!");
        m.put("engage.likeSubscribe", "Don't forget to subscribe!");
        m.put("engage.subscribeCta", "Don't forget to subscribe!");
        m.put("engage.didYou", "Did you get it right?");
        m.put("engage.subscribe", "More coloring adventures next!");
        m.put("engage.next", "Ready for another one?");
        m.put("engage.howMany", "How many did you get?");
        m.put("engage.comment", "What did you see first?");
        m.put("engage.kids.positive", "Great thinking!");
        m.put("sample.dinosaur.answer", "It's a dinosaur!");
        m.put("sample.dinosaur.name", "Dinosaur");
        m.put("multi.howMany", "How many did you get?");
        m.put("multi.allThree", "Did you get all three?");
        m.put("multi.ready", "Ready for another challenge?");
        putChristmasEn(m);
        putWinterEn(m);
        putSummerEn(m);
        return m;
    }

    private Map<String, String> pt() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("intro.default", "Vamos Brincar!");
        m.put("outro.default", "Obrigado por jogar!");
        m.put("quiz.canYouGuess", "Você Consegue Adivinhar?");
        m.put("quiz.guessCharacter", "Quem é esse?");
        m.put("quiz.guessAnimal", "Você consegue adivinhar o animal?");
        m.put("header.playTitle", "ADIVINHE O ANIMAL!");
        m.put("quiz.whatCouldItBe", "O que será?");
        m.put("quiz.anyGuesses", "Algum palpite?");
        m.put("quiz.anotherClue", "Olhe com atenção!");
        m.put("quiz.recognize", "Aqui vai mais uma pista!");
        m.put("quiz.almost", "Está quase pronto!");
        m.put("quiz.lastChance", "Última chance!");
        m.put("quiz.countdown", "3, 2, 1!");
        m.put("badge.level", "NÍVEL {0}");
        m.put("quiz.clueLabel", "DICA {0}");
        m.put("difficulty.easy", "FÁCIL");
        m.put("difficulty.medium", "MÉDIO");
        m.put("difficulty.hard", "DIFÍCIL");
        m.put("quiz.didYouGetIt", "Você acertou?");
        m.put("quiz.clue", "Aqui vai mais uma pista!");
        m.put("quiz.checkpoint25", "Você está conseguindo adivinhar?");
        m.put("quiz.checkpoint50", "Já tem um palpite?");
        m.put("quiz.checkpoint75", "Quase lá — consegue adivinhar?");
        m.put("celebrate.congrats", "Parabéns!");
        m.put("celebrate.greatJob", "Parabéns!");
        m.put("celebrate.youGotIt", "É isso!");
        m.put("celebrate.amazing", "Incrível!");
        m.put("celebrate.guessCorrectly", "Foi esse o seu palpite?");
        m.put("celebrate.wellDone", "Mandou bem!");
        m.put("engage.likeIfRight", "Você acertou?");
        m.put("engage.likeIfGuess", "Deixe seu like se você acertou!");
        m.put("engage.likeSubscribe", "Não esqueça de se inscrever!");
        m.put("engage.subscribeCta", "Não esqueça de se inscrever!");
        m.put("engage.didYou", "Você acertou?");
        m.put("engage.subscribe", "Mais aventuras de colorir em breve!");
        m.put("engage.next", "Quer mais um desafio?");
        m.put("engage.howMany", "Quantos você acertou?");
        m.put("engage.comment", "O que você viu primeiro?");
        m.put("engage.kids.positive", "Muito bem pensado!");
        m.put("sample.dinosaur.answer", "É um dinossauro!");
        m.put("sample.dinosaur.name", "Dinossauro");
        m.put("multi.howMany", "Quantos você acertou?");
        m.put("multi.allThree", "Você acertou os três?");
        m.put("multi.ready", "Preparado para outro desafio?");
        putChristmasPt(m);
        putWinterPt(m);
        putSummerPt(m);
        return m;
    }

    private static void putChristmasEn(Map<String, String> m) {
        String p = SeasonalThemeId.CHRISTMAS.wireName() + ".";
        m.put(p + "header.playTitle", "CHRISTMAS MYSTERY!");
        m.put(p + "quiz.guessAnimal", "Can you guess this Christmas mystery?");
        m.put(p + "quiz.canYouGuess", "Can you guess this Christmas mystery?");
        m.put(p + "quiz.clue", "Here's your next clue!");
        m.put(p + "quiz.recognize", "Here's your next clue!");
        m.put(p + "quiz.anotherClue", "Here's your next clue!");
        m.put(p + "quiz.almost", "Christmas magic is almost here!");
        m.put(p + "quiz.checkpoint75", "Christmas magic is almost here!");
        m.put(p + "quiz.lastChance", "Christmas magic is almost here!");
        m.put(p + "celebrate.greatJob", "Great job!");
        m.put(p + "celebrate.congrats", "Great job!");
        m.put(p + "celebrate.wellDone", "Great job!");
        // Keep Christmas outro / subscribe CTA text aligned with common/subscribe.wav
        // so the ending narration is not rejected by phrase mismatch.
        m.put(p + "outro.default", "Don't forget to subscribe!");
        m.put(p + "engage.subscribeCta", "Don't forget to subscribe!");
        m.put(p + "engage.subscribe", "Don't forget to subscribe!");
    }

    private static void putChristmasPt(Map<String, String> m) {
        String p = SeasonalThemeId.CHRISTMAS.wireName() + ".";
        m.put(p + "header.playTitle", "MISTÉRIO DE NATAL!");
        m.put(p + "quiz.guessAnimal", "Você consegue adivinhar este mistério de Natal?");
        m.put(p + "quiz.canYouGuess", "Você consegue adivinhar este mistério de Natal?");
        m.put(p + "quiz.clue", "Lá vai mais uma pista!");
        m.put(p + "quiz.recognize", "Lá vai mais uma pista!");
        m.put(p + "quiz.anotherClue", "Lá vai mais uma pista!");
        m.put(p + "quiz.almost", "A magia do Natal está chegando!");
        m.put(p + "quiz.checkpoint75", "A magia do Natal está chegando!");
        m.put(p + "quiz.lastChance", "A magia do Natal está chegando!");
        m.put(p + "celebrate.greatJob", "Muito bem!");
        m.put(p + "celebrate.congrats", "Muito bem!");
        m.put(p + "celebrate.wellDone", "Muito bem!");
        m.put(p + "outro.default", "Não esqueça de se inscrever!");
        m.put(p + "engage.subscribeCta", "Não esqueça de se inscrever!");
        m.put(p + "engage.subscribe", "Não esqueça de se inscrever!");
    }

    private static void putWinterEn(Map<String, String> m) {
        String p = SeasonalThemeId.WINTER.wireName() + ".";
        m.put(p + "header.playTitle", "WINTER MYSTERY!");
        m.put(p + "quiz.guessAnimal", "Can you guess this winter mystery?");
        m.put(p + "quiz.canYouGuess", "Can you guess this winter mystery?");
    }

    private static void putWinterPt(Map<String, String> m) {
        String p = SeasonalThemeId.WINTER.wireName() + ".";
        m.put(p + "header.playTitle", "MISTÉRIO DE INVERNO!");
        m.put(p + "quiz.guessAnimal", "Você consegue adivinhar este mistério de inverno?");
        m.put(p + "quiz.canYouGuess", "Você consegue adivinhar este mistério de inverno?");
    }

    private static void putSummerEn(Map<String, String> m) {
        String p = SeasonalThemeId.SUMMER.wireName() + ".";
        m.put(p + "header.playTitle", "SUMMER CHALLENGE!");
        m.put(p + "quiz.guessAnimal", "Can you guess this summer challenge?");
        m.put(p + "quiz.canYouGuess", "Can you guess this summer challenge?");
    }

    private static void putSummerPt(Map<String, String> m) {
        String p = SeasonalThemeId.SUMMER.wireName() + ".";
        m.put(p + "header.playTitle", "DESAFIO DE VERÃO!");
        m.put(p + "quiz.guessAnimal", "Você consegue adivinhar este desafio de verão?");
        m.put(p + "quiz.canYouGuess", "Você consegue adivinhar este desafio de verão?");
    }
}
