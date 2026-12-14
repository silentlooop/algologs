package com.algologs.harness;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.algologs.harness.InputGenerator.Kind;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.Stack;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class InputGeneratorTest {

    private static final int N = 1024;
    private static final long SEED = 42L;

    /** One method per parameter type; reflection gives us real generic {@link Type}s. */
    @SuppressWarnings("unused")
    static class Signatures {
        void intArray(int[] p) {}
        void longArray(long[] p) {}
        void doubleArray(double[] p) {}
        void charArray(char[] p) {}
        void string(String p) {}
        void stringArray(String[] p) {}
        void intGrid(int[][] p) {}
        void charGrid(char[][] p) {}
        void listInteger(List<Integer> p) {}
        void arrayListInteger(ArrayList<Integer> p) {}
        void linkedListInteger(LinkedList<Integer> p) {}
        void listString(List<String> p) {}
        void setInteger(Set<Integer> p) {}
        void hashSetInteger(HashSet<Integer> p) {}
        void treeSetInteger(TreeSet<Integer> p) {}
        void mapIntegerInteger(Map<Integer, Integer> p) {}
        void hashMapIntegerInteger(HashMap<Integer, Integer> p) {}
        void treeMapIntegerInteger(TreeMap<Integer, Integer> p) {}
        void queueInteger(Queue<Integer> p) {}
        void dequeInteger(Deque<Integer> p) {}
        void arrayDequeInteger(ArrayDeque<Integer> p) {}
        void stackInteger(Stack<Integer> p) {}
        void priorityQueueInteger(PriorityQueue<Integer> p) {}
        void graph(List<List<Integer>> p) {}
        void intScalar(int p) {}
        void longScalar(long p) {}
        void booleanScalar(boolean p) {}
        void charScalar(char p) {}
        void doubleScalar(double p) {}

        // unsupported
        void boxedArray(Integer[] p) {}
        void floatArray(float[] p) {}
        void rawList(@SuppressWarnings("rawtypes") List p) {}
        void listLong(List<Long> p) {}
        void setString(Set<String> p) {}
        void mapStringInteger(Map<String, Integer> p) {}
        void wildcard(List<? extends Number> p) {}
        void object(Object p) {}
        void boxedInteger(Integer p) {}
        void longGrid(long[][] p) {}
        void arrayListString(ArrayList<String> p) {}
        void listOfSets(List<Set<Integer>> p) {}
        void collection(Collection<Integer> p) {}
    }

    static Type typeOf(String method) {
        for (Method m : Signatures.class.getDeclaredMethods()) {
            if (m.getName().equals(method)) return m.getGenericParameterTypes()[0];
        }
        throw new IllegalArgumentException(method);
    }

    static Stream<Arguments> supportedTypes() {
        return Stream.of(
                Arguments.of("intArray", Kind.INT_ARRAY),
                Arguments.of("longArray", Kind.LONG_ARRAY),
                Arguments.of("doubleArray", Kind.DOUBLE_ARRAY),
                Arguments.of("charArray", Kind.CHAR_ARRAY),
                Arguments.of("string", Kind.STRING),
                Arguments.of("stringArray", Kind.STRING_ARRAY),
                Arguments.of("intGrid", Kind.INT_GRID),
                Arguments.of("charGrid", Kind.CHAR_GRID),
                Arguments.of("listInteger", Kind.LIST_INTEGER),
                Arguments.of("arrayListInteger", Kind.ARRAY_LIST_INTEGER),
                Arguments.of("linkedListInteger", Kind.LINKED_LIST_INTEGER),
                Arguments.of("listString", Kind.LIST_STRING),
                Arguments.of("setInteger", Kind.SET_INTEGER),
                Arguments.of("hashSetInteger", Kind.HASH_SET_INTEGER),
                Arguments.of("treeSetInteger", Kind.TREE_SET_INTEGER),
                Arguments.of("mapIntegerInteger", Kind.MAP_INTEGER_INTEGER),
                Arguments.of("hashMapIntegerInteger", Kind.HASH_MAP_INTEGER_INTEGER),
                Arguments.of("treeMapIntegerInteger", Kind.TREE_MAP_INTEGER_INTEGER),
                Arguments.of("queueInteger", Kind.QUEUE_INTEGER),
                Arguments.of("dequeInteger", Kind.DEQUE_INTEGER),
                Arguments.of("arrayDequeInteger", Kind.ARRAY_DEQUE_INTEGER),
                Arguments.of("stackInteger", Kind.STACK_INTEGER),
                Arguments.of("priorityQueueInteger", Kind.PRIORITY_QUEUE_INTEGER),
                Arguments.of("graph", Kind.GRAPH),
                Arguments.of("intScalar", Kind.INT),
                Arguments.of("longScalar", Kind.LONG),
                Arguments.of("booleanScalar", Kind.BOOLEAN),
                Arguments.of("charScalar", Kind.CHAR),
                Arguments.of("doubleScalar", Kind.DOUBLE));
    }

    @ParameterizedTest
    @MethodSource("supportedTypes")
    void resolvesEverySupportedType(String method, Kind expected) {
        assertEquals(expected, InputGenerator.kindOf(typeOf(method)));
    }

    @Test
    void everyKindIsCoveredByTheTypeTable() {
        Set<Kind> covered = new HashSet<>();
        supportedTypes().forEach(a -> covered.add((Kind) a.get()[1]));
        assertEquals(InputGenerator.supportedKinds(), covered);
    }

    @ParameterizedTest
    @ValueSource(strings = {"boxedArray", "floatArray", "rawList", "listLong", "setString",
            "mapStringInteger", "wildcard", "object", "boxedInteger", "longGrid",
            "arrayListString", "listOfSets", "collection"})
    void rejectsUnsupportedTypes(String method) {
        assertNull(InputGenerator.kindOf(typeOf(method)));
    }

    @Test
    void typeNamesAreReadable() {
        assertEquals("Integer[]", InputGenerator.typeName(typeOf("boxedArray")));
        assertEquals("Map<String,Integer>", InputGenerator.typeName(typeOf("mapStringInteger")));
        assertEquals("List<? extends Number>", InputGenerator.typeName(typeOf("wildcard")));
        assertEquals("List", InputGenerator.typeName(typeOf("rawList")));
    }

    @Test
    void labelsMatchSpecNames() {
        assertEquals("List<List<Integer>>", Kind.GRAPH.label);
        assertEquals("Map<Integer,Integer>", Kind.MAP_INTEGER_INTEGER.label);
        assertEquals("int[]", Kind.INT_ARRAY.label);
    }

    // ------------------------------------------------------------------ generation, every kind

    static Object gen(Kind k, int n, Shape s) {
        return InputGenerator.generate(k, n, s, InputGenerator.random(SEED, n, 0));
    }

    /** Elements in iteration order for ordered kinds (stack: bottom to top, deque: head to tail). */
    @SuppressWarnings("unchecked")
    static List<Comparable<Object>> elements(Kind k, Object v) {
        List<Object> out = new ArrayList<>();
        switch (k) {
            case INT_ARRAY -> { for (int x : (int[]) v) out.add(x); }
            case LONG_ARRAY -> { for (long x : (long[]) v) out.add(x); }
            case DOUBLE_ARRAY -> { for (double x : (double[]) v) out.add(x); }
            case CHAR_ARRAY -> { for (char x : (char[]) v) out.add(x); }
            case STRING -> { for (char x : ((String) v).toCharArray()) out.add(x); }
            case STRING_ARRAY -> out.addAll(Arrays.asList((String[]) v));
            default -> out.addAll((Collection<Object>) v);
        }
        List<Comparable<Object>> c = new ArrayList<>();
        for (Object o : out) c.add((Comparable<Object>) o);
        return c;
    }

    static boolean nonDecreasing(List<Comparable<Object>> l) {
        for (int i = 1; i < l.size(); i++) if (l.get(i - 1).compareTo(l.get(i)) > 0) return false;
        return true;
    }

    static boolean nonIncreasing(List<Comparable<Object>> l) {
        for (int i = 1; i < l.size(); i++) if (l.get(i - 1).compareTo(l.get(i)) < 0) return false;
        return true;
    }

    static Stream<Kind> orderedKinds() {
        return Arrays.stream(Kind.values()).filter(k -> k.ordered);
    }

    @ParameterizedTest
    @MethodSource("orderedKinds")
    void orderedKindsHonourShape(Kind k) {
        List<Comparable<Object>> sorted = elements(k, gen(k, N, Shape.SORTED));
        List<Comparable<Object>> random = elements(k, gen(k, N, Shape.RANDOM));
        List<Comparable<Object>> reversed = elements(k, gen(k, N, Shape.REVERSED));

        assertEquals(N, sorted.size());
        assertEquals(N, random.size());
        assertEquals(N, reversed.size());
        assertTrue(nonDecreasing(sorted), "SORTED must be ascending");
        assertTrue(nonIncreasing(reversed), "REVERSED must be descending");
        assertFalse(nonDecreasing(random), "RANDOM must not be sorted");
        assertFalse(nonIncreasing(random), "RANDOM must not be reverse sorted");

        // All shapes share the same multiset of values.
        List<Comparable<Object>> r = new ArrayList<>(random);
        r.sort(null);
        assertEquals(sorted, r);
        List<Comparable<Object>> rev = new ArrayList<>(reversed);
        rev.sort(null);
        assertEquals(sorted, rev);
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"INT_ARRAY", "LONG_ARRAY", "DOUBLE_ARRAY",
            "LIST_INTEGER", "ARRAY_LIST_INTEGER", "LINKED_LIST_INTEGER", "QUEUE_INTEGER",
            "DEQUE_INTEGER", "ARRAY_DEQUE_INTEGER", "STACK_INTEGER", "PRIORITY_QUEUE_INTEGER"})
    void numericValuesAreInZeroToTenN(Kind k) {
        for (Shape s : Shape.values()) {
            Object v = gen(k, N, s);
            List<Object> values = new ArrayList<>();
            if (v instanceof int[] a) for (int x : a) values.add(x);
            else if (v instanceof long[] a) for (long x : a) values.add(x);
            else if (v instanceof double[] a) for (double x : a) values.add(x);
            else values.addAll((Collection<?>) v);
            assertEquals(N, values.size(), k + " size");
            for (Object o : values) {
                double d = ((Number) o).doubleValue();
                assertTrue(d >= 0 && d < 10.0 * N, k + " value out of range: " + d);
            }
        }
    }

    @Test
    void numbersUseTheWholeRange() {
        int[] a = (int[]) gen(Kind.INT_ARRAY, N, Shape.RANDOM);
        int max = Arrays.stream(a).max().orElseThrow();
        assertTrue(max > 9 * N, "values should spread over [0, 10n), max was " + max);
    }

    @ParameterizedTest
    @EnumSource(Shape.class)
    void charsAndStringsAreLowercase(Shape s) {
        char[] chars = (char[]) gen(Kind.CHAR_ARRAY, N, s);
        assertEquals(N, chars.length);
        for (char c : chars) assertTrue(c >= 'a' && c <= 'z');

        String str = (String) gen(Kind.STRING, N, s);
        assertEquals(N, str.length());
        assertTrue(str.chars().allMatch(c -> c >= 'a' && c <= 'z'));

        String[] words = (String[]) gen(Kind.STRING_ARRAY, N, s);
        assertEquals(N, words.length);
        for (String w : words) assertTrue(w.matches("[a-z]{8}"), w);

        @SuppressWarnings("unchecked")
        List<String> wordList = (List<String>) gen(Kind.LIST_STRING, N, s);
        assertEquals(N, wordList.size());
        assertInstanceOf(ArrayList.class, wordList);
        for (String w : wordList) assertTrue(w.matches("[a-z]{8}"), w);
    }

    @ParameterizedTest
    @ValueSource(ints = {16, 32, 100, 1024, 131072})
    void gridsAreSqrtNBySqrtN(int n) {
        int side = (int) Math.round(Math.sqrt(n));
        int[][] g = (int[][]) gen(Kind.INT_GRID, n, Shape.SORTED); // shape ignored: always random
        assertEquals(side, g.length);
        for (int[] row : g) {
            assertEquals(side, row.length);
            for (int x : row) assertTrue(x >= 0 && x < 10 * n);
        }
        char[][] c = (char[][]) gen(Kind.CHAR_GRID, n, Shape.REVERSED);
        assertEquals(side, c.length);
        for (char[] row : c) {
            assertEquals(side, row.length);
            for (char x : row) assertTrue(x >= 'a' && x <= 'z');
        }
        assertTrue(Math.abs(side * side - n) <= 2 * side + 1, "total cells should be ~n");
    }

    @Test
    void gridsAreRandomNotSorted() {
        int[][] g = (int[][]) gen(Kind.INT_GRID, N, Shape.SORTED);
        int[] flat = Arrays.stream(g).flatMapToInt(Arrays::stream).toArray();
        int[] sorted = flat.clone();
        Arrays.sort(sorted);
        assertFalse(Arrays.equals(flat, sorted));
    }

    @Test
    void listImplementations() {
        assertInstanceOf(ArrayList.class, gen(Kind.LIST_INTEGER, N, Shape.RANDOM));
        assertInstanceOf(ArrayList.class, gen(Kind.ARRAY_LIST_INTEGER, N, Shape.RANDOM));
        assertInstanceOf(LinkedList.class, gen(Kind.LINKED_LIST_INTEGER, N, Shape.RANDOM));
        assertInstanceOf(ArrayDeque.class, gen(Kind.QUEUE_INTEGER, N, Shape.RANDOM));
        assertInstanceOf(ArrayDeque.class, gen(Kind.DEQUE_INTEGER, N, Shape.RANDOM));
        assertInstanceOf(ArrayDeque.class, gen(Kind.ARRAY_DEQUE_INTEGER, N, Shape.RANDOM));
        assertInstanceOf(Stack.class, gen(Kind.STACK_INTEGER, N, Shape.RANDOM));
        assertInstanceOf(PriorityQueue.class, gen(Kind.PRIORITY_QUEUE_INTEGER, N, Shape.RANDOM));
    }

    @Test
    void stackTopIsLastElementInShapeOrder() {
        @SuppressWarnings("unchecked")
        Stack<Integer> sorted = (Stack<Integer>) gen(Kind.STACK_INTEGER, N, Shape.SORTED);
        int max = sorted.stream().mapToInt(Integer::intValue).max().orElseThrow();
        assertEquals(max, sorted.peek());
        @SuppressWarnings("unchecked")
        Stack<Integer> reversed = (Stack<Integer>) gen(Kind.STACK_INTEGER, N, Shape.REVERSED);
        int min = reversed.stream().mapToInt(Integer::intValue).min().orElseThrow();
        assertEquals(min, reversed.peek());
    }

    @Test
    void queueHeadIsFirstElementInShapeOrder() {
        @SuppressWarnings("unchecked")
        Queue<Integer> q = (Queue<Integer>) gen(Kind.QUEUE_INTEGER, N, Shape.SORTED);
        int min = q.stream().mapToInt(Integer::intValue).min().orElseThrow();
        assertEquals(min, q.peek());
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"SET_INTEGER", "HASH_SET_INTEGER", "TREE_SET_INTEGER"})
    void setsHaveNDistinctInts(Kind k) {
        for (Shape s : Shape.values()) {
            @SuppressWarnings("unchecked")
            Set<Integer> set = (Set<Integer>) gen(k, N, s);
            assertEquals(N, set.size());
            for (int x : set) assertTrue(x >= 0 && x < 10 * N);
            assertInstanceOf((Class<?>) (k == Kind.TREE_SET_INTEGER ? TreeSet.class : HashSet.class), set);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class,
            names = {"MAP_INTEGER_INTEGER", "HASH_MAP_INTEGER_INTEGER", "TREE_MAP_INTEGER_INTEGER"})
    void mapsHaveNEntries(Kind k) {
        @SuppressWarnings("unchecked")
        Map<Integer, Integer> map = (Map<Integer, Integer>) gen(k, N, Shape.RANDOM);
        assertEquals(N, map.size());
        assertInstanceOf((Class<?>) (k == Kind.TREE_MAP_INTEGER_INTEGER ? TreeMap.class : HashMap.class), map);
        for (Map.Entry<Integer, Integer> e : map.entrySet()) {
            assertTrue(e.getKey() >= 0 && e.getKey() < 10 * N);
            assertTrue(e.getValue() >= 0 && e.getValue() < 10 * N);
        }
    }

    @Test
    void priorityQueueHasNElements() {
        @SuppressWarnings("unchecked")
        PriorityQueue<Integer> pq = (PriorityQueue<Integer>) gen(Kind.PRIORITY_QUEUE_INTEGER, N, Shape.SORTED);
        assertEquals(N, pq.size());
        int min = pq.stream().mapToInt(Integer::intValue).min().orElseThrow();
        assertEquals(min, pq.peek());
    }

    @ParameterizedTest
    @ValueSource(ints = {16, 1000, 4096})
    void graphIsUndirectedConnectedWithAbout2nEdges(int n) {
        @SuppressWarnings("unchecked")
        List<List<Integer>> adj = (List<List<Integer>>) gen(Kind.GRAPH, n, Shape.RANDOM);
        assertEquals(n, adj.size());
        long degreeSum = 0;
        for (int u = 0; u < n; u++) {
            for (int v : adj.get(u)) {
                assertTrue(v >= 0 && v < n);
                assertNotEquals(u, v, "no self loops");
                assertTrue(adj.get(v).contains(u), "edge " + u + "-" + v + " must be undirected");
            }
            degreeSum += adj.get(u).size();
        }
        assertEquals(2L * (2 * n), degreeSum, "n-1 tree edges + n+1 extra edges = 2n edges");

        // connected: BFS from 0 reaches every node
        boolean[] seen = new boolean[n];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        q.add(0);
        seen[0] = true;
        int count = 1;
        while (!q.isEmpty()) {
            for (int v : adj.get(q.poll())) {
                if (!seen[v]) { seen[v] = true; count++; q.add(v); }
            }
        }
        assertEquals(n, count);
    }

    // ------------------------------------------------------------------ determinism

    @ParameterizedTest
    @EnumSource(Kind.class)
    void sameSeedGivesSameInput(Kind k) {
        Kind[] kinds = {k};
        for (Shape s : Shape.values()) {
            Object a = InputGenerator.generateArgs(kinds, 256, s, 7L)[0];
            Object b = InputGenerator.generateArgs(kinds, 256, s, 7L)[0];
            assertTrue(deepEquals(a, b), k + " " + s + " must be reproducible");
        }
    }

    @Test
    void differentSeedGivesDifferentInput() {
        Kind[] kinds = {Kind.INT_ARRAY};
        int[] a = (int[]) InputGenerator.generateArgs(kinds, 256, Shape.RANDOM, 1L)[0];
        int[] b = (int[]) InputGenerator.generateArgs(kinds, 256, Shape.RANDOM, 2L)[0];
        assertFalse(Arrays.equals(a, b));
    }

    @Test
    void parametersGetIndependentStreams() {
        Kind[] kinds = {Kind.INT_ARRAY, Kind.INT_ARRAY};
        Object[] args = InputGenerator.generateArgs(kinds, 256, Shape.RANDOM, 1L);
        assertFalse(Arrays.equals((int[]) args[0], (int[]) args[1]));
    }

    static boolean deepEquals(Object a, Object b) {
        if (a instanceof PriorityQueue<?> pa && b instanceof PriorityQueue<?> pb) {
            return Arrays.equals(pa.toArray(), pb.toArray());
        }
        if (a instanceof Collection<?> ca && b instanceof Collection<?> cb
                && !(a instanceof Set) && !(a instanceof List)) {
            return Arrays.equals(ca.toArray(), cb.toArray()); // ArrayDeque has identity equals
        }
        return Arrays.deepEquals(new Object[] {a}, new Object[] {b});
    }

    // ------------------------------------------------------------------ copies

    @ParameterizedTest
    @EnumSource(Kind.class)
    void copiesAreEqualAndIndependent(Kind k) {
        Object original = gen(k, 64, Shape.RANDOM);
        Object copy = InputGenerator.copy(k, original);
        assertTrue(deepEquals(original, copy), k + " copy must equal original");
        assertSame(original.getClass(), copy.getClass(), k + " copy must keep the concrete type");
        if (k.scalar || k == Kind.STRING) {
            return; // immutable
        }
        assertNotSame(original, copy);
        Object snapshot = InputGenerator.copy(k, original);
        mutate(copy);
        assertTrue(deepEquals(original, snapshot), k + " mutating a copy must not touch the original");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void mutate(Object v) {
        if (v instanceof int[] a) a[0] = -1;
        else if (v instanceof long[] a) a[0] = -1;
        else if (v instanceof double[] a) a[0] = -1;
        else if (v instanceof char[] a) a[0] = '#';
        else if (v instanceof String[] a) a[0] = "#";
        else if (v instanceof int[][] g) g[0][0] = -1;
        else if (v instanceof char[][] g) g[0][0] = '#';
        else if (v instanceof Map m) m.clear();
        else if (v instanceof List l && !l.isEmpty() && l.get(0) instanceof List inner) inner.clear();
        else if (v instanceof Collection c) c.clear();
        else throw new AssertionError("cannot mutate " + v.getClass());
    }

    @Test
    void copyArgsCopiesEveryParameter() {
        Kind[] kinds = {Kind.INT_ARRAY, Kind.INT, Kind.GRAPH};
        Object[] base = InputGenerator.generateArgs(kinds, 64, Shape.RANDOM, SEED);
        Object[] copy = InputGenerator.copyArgs(kinds, base);
        assertNotSame(base[0], copy[0]);
        assertArrayEquals((int[]) base[0], (int[]) copy[0]);
        assertEquals(base[1], copy[1]);
        assertNotSame(base[2], copy[2]);
        assertEquals(base[2], copy[2]);
    }

    // ------------------------------------------------------------------ scalar rule & shapes

    @Test
    void onlyScalarsFirstIntGetsN() {
        Kind[] kinds = {Kind.INT, Kind.INT, Kind.BOOLEAN};
        for (int n : new int[] {16, 1024, 131072}) {
            Object[] args = InputGenerator.generateArgs(kinds, n, Shape.RANDOM, SEED);
            assertEquals(n, args[0]);
            int other = (Integer) args[1];
            assertTrue(other >= 0 && other < n, "second int random in [0, n)");
            assertInstanceOf(Boolean.class, args[2]);
        }
    }

    @Test
    void onlyScalarsFirstLongGetsN() {
        Kind[] kinds = {Kind.DOUBLE, Kind.LONG, Kind.INT, Kind.CHAR};
        Object[] args = InputGenerator.generateArgs(kinds, 4096, Shape.RANDOM, SEED);
        assertInstanceOf(Double.class, args[0]);
        assertEquals(4096L, args[1]);
        int other = (Integer) args[2];
        assertTrue(other >= 0 && other < 4096);
        char c = (Character) args[3];
        assertTrue(c >= 'a' && c <= 'z');
    }

    @Test
    void withCollectionEveryIntegralIsRandomBelowN() {
        Kind[] kinds = {Kind.INT_ARRAY, Kind.INT, Kind.LONG};
        boolean sawNotN = false;
        for (int i = 0; i < 20; i++) {
            Object[] args = InputGenerator.generateArgs(kinds, 1024, Shape.SORTED, i);
            assertEquals(1024, ((int[]) args[0]).length);
            int target = (Integer) args[1];
            long l = (Long) args[2];
            assertTrue(target >= 0 && target < 1024);
            assertTrue(l >= 0 && l < 1024);
            sawNotN |= target != 1024;
        }
        assertTrue(sawNotN);
    }

    @Test
    void stringCountsAsNonScalarForTheScalarRule() {
        Kind[] kinds = {Kind.STRING, Kind.INT};
        Object[] args = InputGenerator.generateArgs(kinds, 512, Shape.RANDOM, SEED);
        assertEquals(512, ((String) args[0]).length());
        assertTrue((Integer) args[1] < 512);
    }

    @Test
    void otherScalarsAreRandom() {
        SplittableRandom r = new SplittableRandom(1);
        double d = (Double) InputGenerator.generate(Kind.DOUBLE, 16, Shape.RANDOM, r);
        assertTrue(d >= 0 && d < 1);
        assertInstanceOf(Boolean.class, InputGenerator.generate(Kind.BOOLEAN, 16, Shape.RANDOM, r));
        char c = (Character) InputGenerator.generate(Kind.CHAR, 16, Shape.RANDOM, r);
        assertTrue(c >= 'a' && c <= 'z');
    }

    @Test
    void shapesForOrderedAndOrderlessTypes() {
        assertEquals(List.of(Shape.SORTED, Shape.RANDOM, Shape.REVERSED),
                InputGenerator.shapesFor(new Kind[] {Kind.INT_ARRAY, Kind.INT}));
        assertEquals(List.of(Shape.SORTED, Shape.RANDOM, Shape.REVERSED),
                InputGenerator.shapesFor(new Kind[] {Kind.GRAPH, Kind.STACK_INTEGER}));
        assertEquals(List.of(Shape.RANDOM),
                InputGenerator.shapesFor(new Kind[] {Kind.SET_INTEGER, Kind.INT}));
        assertEquals(List.of(Shape.RANDOM), InputGenerator.shapesFor(new Kind[] {Kind.GRAPH}));
        assertEquals(List.of(Shape.RANDOM), InputGenerator.shapesFor(new Kind[] {Kind.INT}));
        assertEquals(List.of(Shape.RANDOM), InputGenerator.shapesFor(new Kind[] {}));
    }

    @Test
    void orderlessKindsIgnoreShape() {
        for (Kind k : new Kind[] {Kind.INT_GRID, Kind.CHAR_GRID, Kind.SET_INTEGER, Kind.HASH_MAP_INTEGER_INTEGER,
                Kind.PRIORITY_QUEUE_INTEGER, Kind.GRAPH}) {
            Object sorted = gen(k, 128, Shape.SORTED);
            Object random = gen(k, 128, Shape.RANDOM);
            assertTrue(deepEquals(sorted, random), k + " must not depend on shape");
        }
    }

    @Test
    void rejectsNonPositiveN() {
        Kind[] kinds = {Kind.INT_ARRAY};
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> InputGenerator.generateArgs(kinds, 0, Shape.RANDOM, SEED));
    }

    @Test
    void largestSizeIsGeneratedForEveryKind() {
        for (Kind k : Kind.values()) {
            Object v = InputGenerator.generateArgs(new Kind[] {k}, 131072, Shape.REVERSED, SEED)[0];
            if (v instanceof Collection<?> c) assertEquals(131072, c.size(), k.label);
            if (v instanceof Map<?, ?> m) assertEquals(131072, m.size(), k.label);
        }
    }
}
