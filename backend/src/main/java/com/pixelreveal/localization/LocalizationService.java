package com.pixelreveal.localization;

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

    public Map<String, Map<String, String>> allDefaults() {
        return Map.copyOf(bundles);
    }

    private Map<String, String> en() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("intro.default", "Pixel Reveal");
        m.put("outro.default", "Thanks for watching!");
        m.put("quiz.canYouGuess", "Can you guess it?");
        m.put("quiz.guessCharacter", "Guess the character!");
        m.put("quiz.guessAnimal", "Can you guess the animal?");
        m.put("quiz.whatCouldItBe", "What could it be?");
        m.put("quiz.anyGuesses", "Any guesses?");
        m.put("quiz.anotherClue", "Here's another clue!");
        m.put("quiz.recognize", "Do you recognize it?");
        m.put("quiz.almost", "Almost there!");
        m.put("quiz.lastChance", "Last chance!");
        m.put("quiz.didYouGetIt", "Did you get it right?");
        m.put("quiz.clue", "Here's a clue!");
        m.put("celebrate.congrats", "Congratulations!");
        m.put("celebrate.greatJob", "Great job!");
        m.put("celebrate.youGotIt", "You got it!");
        m.put("celebrate.amazing", "Amazing!");
        m.put("celebrate.guessCorrectly", "Did you guess correctly?");
        m.put("celebrate.wellDone", "Well done!");
        m.put("engage.likeIfRight", "Like if you got it right!");
        m.put("engage.didYou", "Did you get it right?");
        m.put("engage.subscribe", "Subscribe for more challenges!");
        m.put("engage.next", "Ready for the next challenge?");
        m.put("engage.howMany", "How many did you get right?");
        m.put("engage.comment", "Tell us your guess in the comments!");
        m.put("engage.kids.positive", "Great thinking!");
        m.put("sample.dinosaur.answer", "It's a dinosaur!");
        m.put("sample.dinosaur.name", "Dinosaur");
        m.put("multi.howMany", "How many did you get right?");
        m.put("multi.allThree", "Did you get all three?");
        m.put("multi.ready", "Ready for another challenge?");
        return m;
    }

    private Map<String, String> pt() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("intro.default", "Pixel Reveal Brasil");
        m.put("outro.default", "Obrigado por assistir!");
        m.put("quiz.canYouGuess", "Você consegue adivinhar?");
        m.put("quiz.guessCharacter", "Adivinhe o personagem!");
        m.put("quiz.guessAnimal", "Você consegue adivinhar o animal?");
        m.put("quiz.whatCouldItBe", "O que será?");
        m.put("quiz.anyGuesses", "Algum palpite?");
        m.put("quiz.anotherClue", "Aqui vai mais uma pista!");
        m.put("quiz.recognize", "Você reconhece?");
        m.put("quiz.almost", "Está quase pronto!");
        m.put("quiz.lastChance", "Última chance!");
        m.put("quiz.didYouGetIt", "Você acertou?");
        m.put("quiz.clue", "Aqui vai uma pista!");
        m.put("celebrate.congrats", "Parabéns!");
        m.put("celebrate.greatJob", "Parabéns!");
        m.put("celebrate.youGotIt", "Você acertou!");
        m.put("celebrate.amazing", "Incrível!");
        m.put("celebrate.guessCorrectly", "Você adivinhou corretamente?");
        m.put("celebrate.wellDone", "Mandou bem!");
        m.put("engage.likeIfRight", "Curta se você acertou!");
        m.put("engage.didYou", "Você acertou?");
        m.put("engage.subscribe", "Inscreva-se para mais desafios!");
        m.put("engage.next", "Preparado para o próximo desafio?");
        m.put("engage.howMany", "Quantos você acertou?");
        m.put("engage.comment", "Deixe seu palpite nos comentários!");
        m.put("engage.kids.positive", "Muito bem pensado!");
        m.put("sample.dinosaur.answer", "É um dinossauro!");
        m.put("sample.dinosaur.name", "Dinossauro");
        m.put("multi.howMany", "Quantos você acertou?");
        m.put("multi.allThree", "Você acertou os três?");
        m.put("multi.ready", "Preparado para outro desafio?");
        return m;
    }
}
