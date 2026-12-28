package com.pixelreveal.project;

import com.pixelreveal.project.model.ProjectModels.Difficulty;
import com.pixelreveal.project.model.ProjectModels.RevealBias;
import com.pixelreveal.project.model.ProjectModels.RevealMode;

import java.util.List;

/**
 * Defaults implied by a difficulty level. Every value is only a fallback: explicit manifest settings win.
 *
 * @param silhouetteHint opacity of the final colors under unpainted color-by-number cells
 */
public record DifficultyPreset(Difficulty difficulty, RevealMode revealMode, int durationSeconds,
                               List<Integer> clueMilestonesPercent, RevealBias revealBias, double silhouetteHint) {

    public static DifficultyPreset of(Difficulty d) {
        return switch (d == null ? Difficulty.EASY : d) {
            // No silhouette ghost — numbers alone for easy; faint tint made the animal obvious before paint.
            // Spread clues across the paint window (~1/3 and ~2/3) so longer videos feel less rushed.
            case EASY -> new DifficultyPreset(Difficulty.EASY, RevealMode.COLOR_BY_NUMBER, 25,
                    List.of(35, 70), RevealBias.FEATURES_EARLY, 0);
            case MEDIUM -> new DifficultyPreset(Difficulty.MEDIUM, RevealMode.HIDDEN_GRID, 30,
                    List.of(32, 68), RevealBias.BALANCED, 0);
            case HARD -> new DifficultyPreset(Difficulty.HARD, RevealMode.MYSTERY_REVEAL, 35,
                    List.of(30, 65), RevealBias.FEATURES_LATE, 0);
        };
    }

    /** Hint used when color-by-number is chosen without an explicit {@code silhouetteHint}. */
    public static final double COLOR_BY_NUMBER_HINT = 0;
}
