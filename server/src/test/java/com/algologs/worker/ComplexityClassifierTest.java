package com.algologs.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.algologs.complexity.Complexity;
import com.algologs.worker.ComplexityClassifier.Classification;
import com.algologs.worker.ComplexityClassifier.ComplexityProfile;
import com.algologs.worker.ComplexityClassifier.Sample;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.LongToDoubleFunction;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class ComplexityClassifierTest {

    private static final int SEEDS = 50;

    private final ComplexityClassifier classifier = new ComplexityClassifier();

    /** Ladder sizes 16, 32, ..., 131072 (as produced by the harness). */
    private static List<Long> ladder(long from, long to) {
        List<Long> sizes = new ArrayList<>();
        for (long n = from; n <= to; n *= 2) {
            sizes.add(n);
        }
        return sizes;
    }

    /** Consecutive sizes (exponential algorithms cannot survive a doubling ladder). */
    private static List<Long> consecutive(long from, long to) {
        List<Long> sizes = new ArrayList<>();
        for (long n = from; n <= to; n++) {
            sizes.add(n);
        }
        return sizes;
    }

    /** t = c·f(n) with uniform ±10% multiplicative noise. */
    private static List<Sample> synthetic(List<Long> sizes, LongToDoubleFunction f, double c, long seed) {
        Random rnd = new Random(seed);
        List<Sample> out = new ArrayList<>();
        for (long n : sizes) {
            double noise = 0.9 + 0.2 * rnd.nextDouble();
            out.add(new Sample(n, c * f.applyAsDouble(n) * noise));
        }
        return out;
    }

    private static List<Long> sizesFor(Complexity c) {
        return c == Complexity.O_2N ? consecutive(10, 24) : ladder(16, 131_072);
    }

    /** Scale so the smallest size takes 0.1 ms (above the 0.05 ms noise floor). */
    private static double scaleFor(Complexity c, List<Long> sizes) {
        return 0.1 / c.apply(sizes.get(0));
    }

    @Nested
    class TimeClassification {

        @ParameterizedTest
        @EnumSource(Complexity.class)
        void classifiesNoisySyntheticSeriesForEveryCandidate(Complexity expected) {
            List<Long> sizes = sizesFor(expected);
            double c = scaleFor(expected, sizes);
            for (long seed = 0; seed < SEEDS; seed++) {
                Classification result = classifier.classifyTime(synthetic(sizes, expected::apply, c, seed));
                assertEquals(expected, result.complexity(), "seed " + seed);
                assertFalse(result.tooSlow());
                assertFalse(result.uncertain(), "seed " + seed + " confidence " + result.confidence());
                assertTrue(result.confidence() >= 0.15 && result.confidence() <= 1.0);
                assertEquals(expected.display(), result.label());
            }
        }

        @ParameterizedTest
        @EnumSource(value = Complexity.class, mode = EnumSource.Mode.EXCLUDE, names = "O_2N")
        void classifiesWithOnlyTheMinimumFivePoints(Complexity expected) {
            List<Long> sizes = ladder(16, 256);
            assertEquals(5, sizes.size());
            double c = scaleFor(expected, sizes);
            for (long seed = 0; seed < SEEDS; seed++) {
                Classification result = classifier.classifyTime(synthetic(sizes, expected::apply, c, seed));
                assertEquals(expected, result.complexity(), "seed " + seed);
            }
        }

        @Test
        void exactSeriesHasNearZeroBestScoreAndFullConfidence() {
            List<Sample> samples = ladder(16, 4096).stream().map(n -> new Sample(n, 1e-3 * n * n)).toList();
            Classification result = classifier.classifyTime(samples);
            assertEquals(Complexity.O_N2, result.complexity());
            assertEquals(1.0, result.confidence(), 1e-9);
            assertEquals(Complexity.O_N2, result.scores().get(0).complexity());
            assertEquals(Complexity.values().length, result.scores().size());
        }

        @Test
        void ignoresSizesBelowNoiseFloor() {
            // True O(n) from n=1024 up; tiny sizes are overhead-dominated garbage below 0.05 ms.
            List<Sample> samples = new ArrayList<>();
            for (long n : ladder(16, 512)) {
                samples.add(new Sample(n, n % 64 == 0 ? 0.049 : 0.0001));
            }
            for (long n : ladder(1024, 8192)) {
                samples.add(new Sample(n, 1e-4 * n));
            }
            Classification result = classifier.classifyTime(samples);
            assertEquals(Complexity.O_N, result.complexity());
            assertFalse(result.uncertain());

            // Sanity check: without the floor the garbage would mislead the fit.
            ComplexityClassifier noFloor = new ComplexityClassifier(5, 0.0, 0.15, 1024);
            assertEquals(Complexity.O_LOG_N, noFloor.classifyTime(samples).complexity());
        }

        @Test
        void sampleExactlyAtThresholdIsKept() {
            List<Sample> samples = new ArrayList<>();
            for (long n : ladder(16, 256)) {
                samples.add(new Sample(n, 0.05 * n / 16.0));
            }
            assertEquals(Complexity.O_N, classifier.classifyTime(samples).complexity());
        }

        @Test
        void fallsBackToAllSamplesWhenEverythingIsBelowNoiseFloor() {
            // A batched binary search: nanoseconds at every size, still clearly logarithmic.
            List<Sample> samples = new ArrayList<>();
            for (long n : ladder(16, 131_072)) {
                samples.add(new Sample(n, 2e-6 * Complexity.O_LOG_N.apply(n)));
            }
            Classification result = classifier.classifyTime(samples);
            assertFalse(result.tooSlow());
            assertEquals(Complexity.O_LOG_N, result.complexity());
        }

        @Test
        void constantTinyTimesClassifyAsConstant() {
            List<Sample> samples = synthetic(ladder(16, 131_072), n -> 1.0, 1e-5, 7);
            assertEquals(Complexity.O_1, classifier.classifyTime(samples).complexity());
        }
    }

    @Nested
    class Uncertainty {

        @Test
        void lowConfidencePrefersSimplerClassAndFlagsUncertain() {
            // Geometric midpoint between n and n log n: both fit about equally badly.
            List<Sample> samples = new ArrayList<>();
            for (long n : ladder(16, 131_072)) {
                double t = Math.sqrt(Complexity.O_N.apply(n) * Complexity.O_N_LOG_N.apply(n)) * 1e-3;
                samples.add(new Sample(n, t));
            }
            Classification result = classifier.classifyTime(samples);
            Complexity top = result.scores().get(0).complexity();
            Complexity runnerUp = result.scores().get(1).complexity();
            assertTrue(result.confidence() < 0.15, "confidence " + result.confidence());
            assertTrue(result.uncertain());
            assertEquals(Complexity.O_N, result.complexity());
            assertEquals(top.isSimplerThan(runnerUp) ? top : runnerUp, result.complexity());
        }

        @Test
        void confidenceIsOneMinusBestOverSecondBest() {
            List<Sample> samples = synthetic(ladder(16, 8192), n -> (double) n, 1e-2, 3);
            Classification result = classifier.classifyTime(samples);
            double expected = 1.0 - result.scores().get(0).cv() / result.scores().get(1).cv();
            assertEquals(expected, result.confidence(), 1e-12);
        }

        @Test
        void customThresholdIsRespected() {
            ComplexityClassifier strict = new ComplexityClassifier(5, 0.05, 0.9999, 1024);
            List<Sample> samples = synthetic(ladder(16, 131_072), n -> (double) n * n, 1e-6, 1);
            Classification result = strict.classifyTime(samples);
            assertTrue(result.uncertain());
            Complexity top = result.scores().get(0).complexity();
            Complexity runnerUp = result.scores().get(1).complexity();
            assertEquals(top.isSimplerThan(runnerUp) ? top : runnerUp, result.complexity());
        }
    }

    @Nested
    class TooSlow {

        @ParameterizedTest
        @ValueSource(ints = {0, 1, 2, 3, 4})
        void fewerThanFivePointsIsTooSlow(int count) {
            List<Sample> samples = synthetic(ladder(16, 16L << Math.max(0, count - 1)), n -> (double) n * n * n, 1, 0)
                    .subList(0, count);
            Classification result = classifier.classifyTime(samples);
            assertTrue(result.tooSlow());
            assertNull(result.complexity());
            assertEquals("≥ O(n³) or exponential (too slow to measure further)", result.label());
            assertEquals(ComplexityClassifier.TOO_SLOW, result.label());
            assertEquals(0.0, result.confidence());
        }

        @Test
        void nullIsTooSlow() {
            assertTrue(classifier.classifyTime(null).tooSlow());
        }

        @Test
        void fivePointsIsEnough() {
            Classification result = classifier.classifyTime(synthetic(ladder(16, 256), n -> (double) n, 0.01, 0));
            assertFalse(result.tooSlow());
        }
    }

    @Nested
    class Memory {

        @Test
        void flatMemoryUnderOneKilobyteIsConstant() {
            List<Sample> samples = new ArrayList<>();
            for (long n : ladder(16, 131_072)) {
                samples.add(new Sample(n, (n % 3) * 300)); // 0..600 bytes, noisy but < 1 KB
            }
            Classification result = classifier.classifyMemory(samples);
            assertEquals(Complexity.O_1, result.complexity());
            assertEquals(1.0, result.confidence());
            assertFalse(result.uncertain());
        }

        @Test
        void flatMemoryWithNegativeBaselineCorrectedValuesIsConstant() {
            List<Sample> samples = new ArrayList<>();
            for (long n : ladder(16, 1024)) {
                samples.add(new Sample(n, -16));
            }
            assertEquals(Complexity.O_1, classifier.classifyMemory(samples).complexity());
        }

        @Test
        void oneKilobyteIsNotFlat() {
            List<Sample> samples = new ArrayList<>();
            for (long n : ladder(16, 1024)) {
                samples.add(new Sample(n, n == 1024 ? 1024 : 100));
            }
            // Not short-circuited by the flat-memory rule: it went through the CV fit.
            assertFalse(classifier.classifyMemory(samples).scores().isEmpty());
        }

        @ParameterizedTest
        @EnumSource(value = Complexity.class, names = {"O_LOG_N", "O_N", "O_N_LOG_N", "O_N2"})
        void classifiesGrowingMemoryWithNoise(Complexity expected) {
            List<Long> sizes = ladder(16, 131_072);
            double c = 2048 / expected.apply(16); // > 1 KB from the start
            for (long seed = 0; seed < SEEDS; seed++) {
                Classification result = classifier.classifyMemory(synthetic(sizes, expected::apply, c, seed));
                assertEquals(expected, result.complexity(), "seed " + seed);
            }
        }

        @Test
        void constantMemoryAboveOneKilobyteIsConstant() {
            List<Sample> samples = synthetic(ladder(16, 131_072), n -> 1.0, 4096, 5);
            assertEquals(Complexity.O_1, classifier.classifyMemory(samples).complexity());
        }

        @Test
        void memoryCandidatesStopAtQuadratic() {
            // Cubic growth can only be reported as the closest memory candidate.
            List<Sample> samples = synthetic(ladder(16, 4096), n -> (double) n * n * n, 1, 0);
            Classification result = classifier.classifyMemory(samples);
            assertEquals(Complexity.O_N2, result.complexity());
            assertEquals(5, result.scores().size());
            assertTrue(result.scores().stream().allMatch(s -> s.complexity().ordinal() <= Complexity.O_N2.ordinal()));
        }

        @Test
        void growingMemoryWithFewerThanFivePointsIsTooSlow() {
            List<Sample> samples = List.of(new Sample(16, 2000), new Sample(32, 4000));
            assertTrue(classifier.classifyMemory(samples).tooSlow());
        }

        @Test
        void flatMemoryWithFewPointsIsStillConstant() {
            List<Sample> samples = List.of(new Sample(16, 10), new Sample(32, 10));
            assertEquals(Complexity.O_1, classifier.classifyMemory(samples).complexity());
        }
    }

    @Nested
    class Profile {

        private List<Sample> series(LongToDoubleFunction f, double c) {
            return synthetic(ladder(16, 131_072), f, c, 11);
        }

        @Test
        void mapsShapesToBestAverageWorstAndSpace() {
            List<Sample> sorted = series(n -> (double) n, 1e-2);            // e.g. insertion sort best case
            List<Sample> random = series(n -> (double) n * n, 1e-5);
            List<Sample> reversed = series(n -> (double) n * n, 2e-5);
            List<Sample> memory = series(n -> (double) n, 8);

            ComplexityProfile profile = classifier.profile(sorted, random, reversed, memory);
            assertEquals(Complexity.O_N, profile.best().complexity());
            assertEquals(Complexity.O_N2, profile.average().complexity());
            assertEquals(Complexity.O_N2, profile.worst().complexity());
            assertEquals(Complexity.O_N, profile.space().complexity());
            assertFalse(profile.uncertain());
            double minConfidence = Math.min(profile.best().confidence(),
                    Math.min(profile.average().confidence(), profile.worst().confidence()));
            assertEquals(minConfidence, profile.confidence(), 1e-12);
        }

        @Test
        void orderlessTypesUseRandomForAllThreeCases() {
            List<Sample> random = series(n -> Complexity.O_N_LOG_N.apply(n), 1e-3);
            ComplexityProfile profile = classifier.profile(null, random, List.of(), List.of(new Sample(16, 0)));
            assertSame(profile.average(), profile.best());
            assertSame(profile.average(), profile.worst());
            assertEquals(Complexity.O_N_LOG_N, profile.average().complexity());
            assertEquals(Complexity.O_1, profile.space().complexity());
        }

        @Test
        void tooSlowShapeIsReportedAndExcludedFromConfidence() {
            List<Sample> sorted = series(n -> (double) n, 1e-2);
            List<Sample> random = series(n -> (double) n * n, 1e-5);
            List<Sample> reversed = random.subList(0, 3);
            ComplexityProfile profile = classifier.profile(sorted, random, reversed, List.of());
            assertTrue(profile.worst().tooSlow());
            assertEquals(ComplexityClassifier.TOO_SLOW, profile.worst().label());
            assertEquals(Math.min(profile.best().confidence(), profile.average().confidence()),
                    profile.confidence(), 1e-12);
        }

        @Test
        void allTooSlowHasZeroConfidence() {
            ComplexityProfile profile = classifier.profile(List.of(), List.of(new Sample(16, 100)), List.of(), List.of());
            assertTrue(profile.average().tooSlow());
            assertEquals(0.0, profile.confidence());
        }

        @Test
        void anyUncertainCaseMarksProfileUncertain() {
            List<Sample> ambiguous = new ArrayList<>();
            for (long n : ladder(16, 131_072)) {
                ambiguous.add(new Sample(n, Math.sqrt(Complexity.O_N.apply(n) * Complexity.O_N_LOG_N.apply(n)) * 1e-3));
            }
            ComplexityProfile profile = classifier.profile(null, series(n -> (double) n, 1e-2), ambiguous, List.of());
            assertTrue(profile.worst().uncertain());
            assertTrue(profile.uncertain());
        }
    }
}
