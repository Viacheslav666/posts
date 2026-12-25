package ru.posts.contests;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ContestEngineTest {

    @Test
    void rouletteWinsWhenChanceIsCertain() {
        ContestEngine engine = new ContestEngine(new Random(1));
        ContestOutcome outcome = engine.evaluate(ContestTypes.ROULETTE, Map.of("winChance", 1.0d), "крутить");
        assertThat(outcome.won()).isTrue();
        assertThat(outcome.status()).isEqualTo("win");
    }

    @Test
    void rouletteLosesWhenChanceIsZero() {
        ContestEngine engine = new ContestEngine(new Random(1));
        ContestOutcome outcome = engine.evaluate(ContestTypes.ROULETTE, Map.of("winChance", 0.0d), "крутить");
        assertThat(outcome.won()).isFalse();
        assertThat(outcome.status()).isEqualTo("lose");
    }

    @Test
    void guessNumberAcceptsSecretAndRejectsMiss() {
        ContestEngine engine = new ContestEngine(new Random(1));
        Map<String, Object> config = Map.of("secret", 17, "min", 1, "max", 50);
        assertThat(engine.evaluate(ContestTypes.GUESS_NUMBER, config, "это 17").won())
                .isTrue();
        ContestOutcome miss = engine.evaluate(ContestTypes.GUESS_NUMBER, config, "10");
        assertThat(miss.won()).isFalse();
        assertThat(miss.replyText()).contains("больше");
        assertThat(engine.evaluate(ContestTypes.GUESS_NUMBER, config, "нет числа")
                        .status())
                .isEqualTo("invalid");
    }

    @Test
    void rpsRequiresRecognizedMove() {
        ContestEngine engine = new ContestEngine(new Random(2));
        assertThat(engine.evaluate(ContestTypes.RPS, Map.of(), "булыжник").status())
                .isEqualTo("invalid");
        ContestOutcome played = engine.evaluate(ContestTypes.RPS, Map.of(), "камень");
        assertThat(played.status()).isIn("win", "lose");
        assertThat(played.replyText()).isNotBlank();
    }

    @Test
    void battleshipHitsPrizeCell() {
        ContestEngine engine = new ContestEngine();
        Map<String, Object> config = Map.of("prizeCells", List.of("B2", "D4"));
        assertThat(engine.evaluate(ContestTypes.BATTLESHIP, config, "стреляю в b2")
                        .won())
                .isTrue();
        assertThat(engine.evaluate(ContestTypes.BATTLESHIP, config, "A1").won()).isFalse();
        assertThat(engine.evaluate(ContestTypes.BATTLESHIP, config, "куда?").status())
                .isEqualTo("invalid");
    }

    @Test
    void mysteryBoxOpensPrizeBox() {
        ContestEngine engine = new ContestEngine();
        Map<String, Object> config = Map.of("boxes", 6, "prizeBoxes", List.of(2, 5));
        assertThat(engine.evaluate(ContestTypes.MYSTERY_BOX, config, "коробка 2")
                        .won())
                .isTrue();
        assertThat(engine.evaluate(ContestTypes.MYSTERY_BOX, config, "1").won()).isFalse();
        assertThat(engine.evaluate(ContestTypes.MYSTERY_BOX, config, "99").status())
                .isEqualTo("invalid");
    }

    @Test
    void safeOpensOnMatchingCode() {
        ContestEngine engine = new ContestEngine();
        Map<String, Object> config = Map.of("code", "2580");
        assertThat(engine.evaluate(ContestTypes.SAFE, config, "код 2580").won()).isTrue();
        assertThat(engine.evaluate(ContestTypes.SAFE, config, "1111").won()).isFalse();
        assertThat(engine.evaluate(ContestTypes.SAFE, config, "откройся").status())
                .isEqualTo("invalid");
    }

    @Test
    void puzzleMatchesNormalizedAnswer() {
        ContestEngine engine = new ContestEngine();
        Map<String, Object> config = Map.of("answer", "Подарок");
        assertThat(engine.evaluate(ContestTypes.PUZZLE, config, "подарок").won())
                .isTrue();
        assertThat(engine.evaluate(ContestTypes.PUZZLE, config, "сюрприз").won())
                .isFalse();
    }

    @Test
    void findPrizeChecksCell() {
        ContestEngine engine = new ContestEngine();
        Map<String, Object> config = Map.of("prizeCell", "C3");
        assertThat(engine.evaluate(ContestTypes.FIND_PRIZE, config, "c3").won()).isTrue();
        assertThat(engine.evaluate(ContestTypes.FIND_PRIZE, config, "A1").won()).isFalse();
    }

    @Test
    void predictionsCanAwardPrizeItem() {
        ContestEngine engine = new ContestEngine();
        Map<String, Object> config = ContestCatalog.defaultConfig(ContestTypes.PREDICTIONS, null);
        ContestOutcome prize = engine.evaluate(ContestTypes.PREDICTIONS, config, "2");
        assertThat(prize.won()).isTrue();
        ContestOutcome plain = engine.evaluate(ContestTypes.PREDICTIONS, config, "шар");
        assertThat(plain.won()).isFalse();
        assertThat(engine.evaluate(ContestTypes.PREDICTIONS, config, "").status())
                .isEqualTo("invalid");
    }
}
