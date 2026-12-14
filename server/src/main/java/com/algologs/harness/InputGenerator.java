package com.algologs.harness;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.SplittableRandom;
import java.util.Stack;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Generates inputs of size {@code n} for every supported {@code solve} parameter type.
 *
 * <p>Plain Java, no dependencies: copied into the job's temp directory and run in the child JVM.
 *
 * <p>Rules (see the project spec and {@code server/docs/harness-protocol.md}):
 *
 * <ul>
 *   <li>Numeric arrays/lists hold values in {@code [0, 10·n)}; chars and strings are lowercase.
 *   <li>{@link Shape#SORTED} / {@link Shape#REVERSED} are the {@link Shape#RANDOM} data sorted
 *       ascending / descending, so all three shapes share one multiset of values.
 *   <li>Order-less types (grids, sets, maps, priority queues, graphs) are always random.
 *   <li>Scalar rule: if {@code solve} has only scalar parameters, the first {@code int}/{@code long}
 *       receives {@code n}; otherwise every {@code int}/{@code long} is random in {@code [0, n)}.
 *   <li>Generation is deterministic for a given {@code (seed, n, parameter index)}.
 * </ul>
 */
public final class InputGenerator {

    /** Length of each generated string in {@code String[]} and {@code List<String>}. */
    public static final int WORD_LENGTH = 8;

    /** Every supported parameter type. {@link #label} is the canonical name used in NDJSON. */
    public enum Kind {
        INT_ARRAY("int[]", true, false),
        LONG_ARRAY("long[]", true, false),
        DOUBLE_ARRAY("double[]", true, false),
        CHAR_ARRAY("char[]", true, false),
        STRING("String", true, false),
        STRING_ARRAY("String[]", true, false),
        INT_GRID("int[][]", false, false),
        CHAR_GRID("char[][]", false, false),
        LIST_INTEGER("List<Integer>", true, false),
        ARRAY_LIST_INTEGER("ArrayList<Integer>", true, false),
        LINKED_LIST_INTEGER("LinkedList<Integer>", true, false),
        LIST_STRING("List<String>", true, false),
        SET_INTEGER("Set<Integer>", false, false),
        HASH_SET_INTEGER("HashSet<Integer>", false, false),
        TREE_SET_INTEGER("TreeSet<Integer>", false, false),
        MAP_INTEGER_INTEGER("Map<Integer,Integer>", false, false),
        HASH_MAP_INTEGER_INTEGER("HashMap<Integer,Integer>", false, false),
        TREE_MAP_INTEGER_INTEGER("TreeMap<Integer,Integer>", false, false),
        QUEUE_INTEGER("Queue<Integer>", true, false),
        DEQUE_INTEGER("Deque<Integer>", true, false),
        ARRAY_DEQUE_INTEGER("ArrayDeque<Integer>", true, false),
        STACK_INTEGER("Stack<Integer>", true, false),
        PRIORITY_QUEUE_INTEGER("PriorityQueue<Integer>", false, false),
        GRAPH("List<List<Integer>>", false, false),
        INT("int", false, true),
        LONG("long", false, true),
        BOOLEAN("boolean", false, true),
        CHAR("char", false, true),
        DOUBLE("double", false, true);

        /** Canonical type name, e.g. {@code "List<Integer>"}. */
        public final String label;
        /** Whether SORTED / REVERSED differ from RANDOM for this type. */
        public final boolean ordered;
        /** Whether this is a scalar (primitive) parameter. */
        public final boolean scalar;

        Kind(String label, boolean ordered, boolean scalar) {
            this.label = label;
            this.ordered = ordered;
            this.scalar = scalar;
        }

        /** True for {@code int} and {@code long}, the scalars the scalar rule applies to. */
        public boolean isIntegral() {
            return this == INT || this == LONG;
        }
    }

    private InputGenerator() {}

    // ------------------------------------------------------------------ type resolution

    /**
     * Maps a reflected (generic) parameter type to a supported {@link Kind}.
     *
     * @return the kind, or {@code null} if the type is not supported
     */
    public static Kind kindOf(Type type) {
        if (type instanceof Class<?> c) {
            if (c == int[].class) return Kind.INT_ARRAY;
            if (c == long[].class) return Kind.LONG_ARRAY;
            if (c == double[].class) return Kind.DOUBLE_ARRAY;
            if (c == char[].class) return Kind.CHAR_ARRAY;
            if (c == String.class) return Kind.STRING;
            if (c == String[].class) return Kind.STRING_ARRAY;
            if (c == int[][].class) return Kind.INT_GRID;
            if (c == char[][].class) return Kind.CHAR_GRID;
            if (c == int.class) return Kind.INT;
            if (c == long.class) return Kind.LONG;
            if (c == boolean.class) return Kind.BOOLEAN;
            if (c == char.class) return Kind.CHAR;
            if (c == double.class) return Kind.DOUBLE;
            return null;
        }
        if (!(type instanceof ParameterizedType p) || !(p.getRawType() instanceof Class<?> raw)) {
            return null;
        }
        Type[] args = p.getActualTypeArguments();
        if (args.length == 1 && args[0] == Integer.class) {
            if (raw == List.class) return Kind.LIST_INTEGER;
            if (raw == ArrayList.class) return Kind.ARRAY_LIST_INTEGER;
            if (raw == LinkedList.class) return Kind.LINKED_LIST_INTEGER;
            if (raw == Set.class) return Kind.SET_INTEGER;
            if (raw == HashSet.class) return Kind.HASH_SET_INTEGER;
            if (raw == TreeSet.class) return Kind.TREE_SET_INTEGER;
            if (raw == java.util.Queue.class) return Kind.QUEUE_INTEGER;
            if (raw == java.util.Deque.class) return Kind.DEQUE_INTEGER;
            if (raw == ArrayDeque.class) return Kind.ARRAY_DEQUE_INTEGER;
            if (raw == Stack.class) return Kind.STACK_INTEGER;
            if (raw == PriorityQueue.class) return Kind.PRIORITY_QUEUE_INTEGER;
            return null;
        }
        if (args.length == 1 && args[0] == String.class && raw == List.class) {
            return Kind.LIST_STRING;
        }
        if (args.length == 1 && raw == List.class
                && args[0] instanceof ParameterizedType inner
                && inner.getRawType() == List.class
                && inner.getActualTypeArguments().length == 1
                && inner.getActualTypeArguments()[0] == Integer.class) {
            return Kind.GRAPH;
        }
        if (args.length == 2 && args[0] == Integer.class && args[1] == Integer.class) {
            if (raw == Map.class) return Kind.MAP_INTEGER_INTEGER;
            if (raw == HashMap.class) return Kind.HASH_MAP_INTEGER_INTEGER;
            if (raw == TreeMap.class) return Kind.TREE_MAP_INTEGER_INTEGER;
        }
        return null;
    }

    /** Human-readable type name without {@code java.lang.} / {@code java.util.} prefixes. */
    public static String typeName(Type type) {
        return type.getTypeName()
                .replace("java.lang.", "")
                .replace("java.util.", "")
                .replace(", ", ",");
    }

    /**
     * Shapes to measure for a parameter list: all three if any parameter is ordered, otherwise only
     * {@link Shape#RANDOM} (the UI shows a single line and the classifier uses RANDOM for all cases).
     */
    public static List<Shape> shapesFor(Kind[] kinds) {
        for (Kind k : kinds) {
            if (k.ordered) {
                return List.of(Shape.values());
            }
        }
        return List.of(Shape.RANDOM);
    }

    /** True when every parameter is a scalar (including the degenerate zero-parameter case). */
    public static boolean onlyScalars(Kind[] kinds) {
        for (Kind k : kinds) {
            if (!k.scalar) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ argument generation

    /**
     * Generates one argument list for {@code solve}, applying the scalar rule.
     *
     * @param n input size, must be {@code >= 1}
     */
    public static Object[] generateArgs(Kind[] kinds, int n, Shape shape, long seed) {
        if (n < 1) {
            throw new IllegalArgumentException("n must be >= 1, was " + n);
        }
        boolean onlyScalars = onlyScalars(kinds);
        boolean sizeAssigned = false;
        Object[] args = new Object[kinds.length];
        for (int i = 0; i < kinds.length; i++) {
            Kind k = kinds[i];
            SplittableRandom rnd = random(seed, n, i);
            if (k.isIntegral() && onlyScalars && !sizeAssigned) {
                sizeAssigned = true;
                args[i] = k == Kind.INT ? (Object) n : (Object) (long) n;
            } else {
                args[i] = generate(k, n, shape, rnd);
            }
        }
        return args;
    }

    /** Deterministic random source for a parameter of a given size. */
    static SplittableRandom random(long seed, int n, int paramIndex) {
        long mixed = seed
                ^ (n * 0x9E3779B97F4A7C15L)
                ^ ((paramIndex + 1L) * 0xC2B2AE3D27D4EB4FL);
        return new SplittableRandom(mixed);
    }

    /**
     * Generates a single value of the given kind. Scalars {@code int}/{@code long} are random in
     * {@code [0, n)} here; the "first integral gets n" part of the scalar rule lives in {@link
     * #generateArgs}.
     */
    public static Object generate(Kind kind, int n, Shape shape, SplittableRandom rnd) {
        Shape s = kind.ordered ? shape : Shape.RANDOM;
        switch (kind) {
            case INT_ARRAY:
                return intArray(n, s, rnd);
            case LONG_ARRAY: {
                long[] a = new long[n];
                for (int i = 0; i < n; i++) a[i] = rnd.nextLong(valueBound(n));
                if (s != Shape.RANDOM) {
                    Arrays.sort(a);
                    if (s == Shape.REVERSED) reverse(a);
                }
                return a;
            }
            case DOUBLE_ARRAY: {
                double[] a = new double[n];
                for (int i = 0; i < n; i++) a[i] = rnd.nextDouble() * valueBound(n);
                if (s != Shape.RANDOM) {
                    Arrays.sort(a);
                    if (s == Shape.REVERSED) reverse(a);
                }
                return a;
            }
            case CHAR_ARRAY:
                return charArray(n, s, rnd);
            case STRING:
                return new String(charArray(n, s, rnd));
            case STRING_ARRAY:
                return words(n, s, rnd);
            case INT_GRID: {
                int side = gridSide(n);
                int[][] g = new int[side][side];
                for (int[] row : g) for (int j = 0; j < side; j++) row[j] = rnd.nextInt(valueBound(n));
                return g;
            }
            case CHAR_GRID: {
                int side = gridSide(n);
                char[][] g = new char[side][side];
                for (char[] row : g) for (int j = 0; j < side; j++) row[j] = letter(rnd);
                return g;
            }
            case LIST_INTEGER:
            case ARRAY_LIST_INTEGER:
                return addAll(new ArrayList<>(n), intArray(n, s, rnd));
            case LINKED_LIST_INTEGER:
                return addAll(new LinkedList<>(), intArray(n, s, rnd));
            case LIST_STRING:
                return new ArrayList<>(Arrays.asList(words(n, s, rnd)));
            case SET_INTEGER:
            case HASH_SET_INTEGER:
                return addAll(new HashSet<>(), distinctInts(n, rnd));
            case TREE_SET_INTEGER:
                return addAll(new TreeSet<>(), distinctInts(n, rnd));
            case MAP_INTEGER_INTEGER:
            case HASH_MAP_INTEGER_INTEGER:
                return fillMap(new HashMap<>(), n, rnd);
            case TREE_MAP_INTEGER_INTEGER:
                return fillMap(new TreeMap<>(), n, rnd);
            case QUEUE_INTEGER:
            case DEQUE_INTEGER:
            case ARRAY_DEQUE_INTEGER:
                return addAll(new ArrayDeque<>(n), intArray(n, s, rnd));
            case STACK_INTEGER:
                return addAll(new Stack<>(), intArray(n, s, rnd));
            case PRIORITY_QUEUE_INTEGER:
                return addAll(new PriorityQueue<>(), intArray(n, Shape.RANDOM, rnd));
            case GRAPH:
                return graph(n, rnd);
            case INT:
                return rnd.nextInt(n);
            case LONG:
                return rnd.nextLong(n);
            case BOOLEAN:
                return rnd.nextBoolean();
            case CHAR:
                return letter(rnd);
            case DOUBLE:
                return rnd.nextDouble();
            default:
                throw new IllegalArgumentException("Unknown kind " + kind);
        }
    }

    // ------------------------------------------------------------------ copies

    /** Copies every argument so that mutations by one {@code solve} call cannot affect another. */
    public static Object[] copyArgs(Kind[] kinds, Object[] args) {
        Object[] out = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            out[i] = copy(kinds[i], args[i]);
        }
        return out;
    }

    /** Deep copy of a generated value (immutable values are returned as is). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object copy(Kind kind, Object v) {
        switch (kind) {
            case INT_ARRAY:
                return ((int[]) v).clone();
            case LONG_ARRAY:
                return ((long[]) v).clone();
            case DOUBLE_ARRAY:
                return ((double[]) v).clone();
            case CHAR_ARRAY:
                return ((char[]) v).clone();
            case STRING_ARRAY:
                return ((String[]) v).clone();
            case INT_GRID: {
                int[][] src = (int[][]) v;
                int[][] g = new int[src.length][];
                for (int i = 0; i < src.length; i++) g[i] = src[i].clone();
                return g;
            }
            case CHAR_GRID: {
                char[][] src = (char[][]) v;
                char[][] g = new char[src.length][];
                for (int i = 0; i < src.length; i++) g[i] = src[i].clone();
                return g;
            }
            case LIST_INTEGER:
            case ARRAY_LIST_INTEGER:
            case LIST_STRING:
                return new ArrayList<>((Collection) v);
            case LINKED_LIST_INTEGER:
                return new LinkedList<>((Collection) v);
            case SET_INTEGER:
            case HASH_SET_INTEGER:
                return new HashSet<>((Collection) v);
            case TREE_SET_INTEGER:
                return new TreeSet<>((SortedSet) v);
            case MAP_INTEGER_INTEGER:
            case HASH_MAP_INTEGER_INTEGER:
                return new HashMap<>((Map) v);
            case TREE_MAP_INTEGER_INTEGER:
                return new TreeMap<>((SortedMap) v);
            case QUEUE_INTEGER:
            case DEQUE_INTEGER:
            case ARRAY_DEQUE_INTEGER:
                return new ArrayDeque<>((Collection) v);
            case STACK_INTEGER: {
                Stack s = new Stack();
                s.addAll((Collection) v);
                return s;
            }
            case PRIORITY_QUEUE_INTEGER:
                return new PriorityQueue<>((PriorityQueue) v);
            case GRAPH: {
                List<List<Integer>> src = (List<List<Integer>>) v;
                List<List<Integer>> g = new ArrayList<>(src.size());
                for (List<Integer> adj : src) g.add(new ArrayList<>(adj));
                return g;
            }
            default:
                // String and scalars are immutable.
                return v;
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Exclusive upper bound for generated numbers: {@code 10·n}. */
    static int valueBound(int n) {
        long b = 10L * n;
        return b > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) b;
    }

    /** Side length of the √n × √n grid used for {@code int[][]} / {@code char[][]}. */
    public static int gridSide(int n) {
        return Math.max(1, (int) Math.round(Math.sqrt(n)));
    }

    private static int[] intArray(int n, Shape s, SplittableRandom rnd) {
        int bound = valueBound(n);
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = rnd.nextInt(bound);
        if (s != Shape.RANDOM) {
            Arrays.sort(a);
            if (s == Shape.REVERSED) reverse(a);
        }
        return a;
    }

    private static char[] charArray(int n, Shape s, SplittableRandom rnd) {
        char[] a = new char[n];
        for (int i = 0; i < n; i++) a[i] = letter(rnd);
        if (s != Shape.RANDOM) {
            Arrays.sort(a);
            if (s == Shape.REVERSED) reverse(a);
        }
        return a;
    }

    private static String[] words(int n, Shape s, SplittableRandom rnd) {
        String[] a = new String[n];
        char[] buf = new char[WORD_LENGTH];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < WORD_LENGTH; j++) buf[j] = letter(rnd);
            a[i] = new String(buf);
        }
        if (s != Shape.RANDOM) {
            Arrays.sort(a);
            if (s == Shape.REVERSED) reverse(a);
        }
        return a;
    }

    /** n distinct ints in {@code [0, 10·n)}, in random order. */
    private static int[] distinctInts(int n, SplittableRandom rnd) {
        int bound = valueBound(n);
        HashSet<Integer> seen = new HashSet<>(n * 2);
        int[] a = new int[n];
        int filled = 0;
        while (filled < n) {
            int v = rnd.nextInt(bound);
            if (seen.add(v)) a[filled++] = v;
        }
        return a;
    }

    private static Map<Integer, Integer> fillMap(Map<Integer, Integer> map, int n, SplittableRandom rnd) {
        int bound = valueBound(n);
        for (int key : distinctInts(n, rnd)) map.put(key, rnd.nextInt(bound));
        return map;
    }

    /**
     * Undirected adjacency list with n nodes and ~2n edges: a random spanning tree (n − 1 edges,
     * so the graph is connected) plus n + 1 random extra edges. No self loops.
     */
    private static List<List<Integer>> graph(int n, SplittableRandom rnd) {
        List<List<Integer>> adj = new ArrayList<>(n);
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>(4));
        for (int v = 1; v < n; v++) addEdge(adj, v, rnd.nextInt(v));
        if (n >= 2) {
            for (int e = 0; e < n + 1; e++) {
                int u = rnd.nextInt(n);
                int v = rnd.nextInt(n - 1);
                if (v >= u) v++; // skip self loop
                addEdge(adj, u, v);
            }
        }
        return adj;
    }

    private static void addEdge(List<List<Integer>> adj, int u, int v) {
        adj.get(u).add(v);
        adj.get(v).add(u);
    }

    private static char letter(SplittableRandom rnd) {
        return (char) ('a' + rnd.nextInt(26));
    }

    private static <C extends Collection<Integer>> C addAll(C c, int[] values) {
        for (int v : values) c.add(v);
        return c;
    }

    private static void reverse(int[] a) {
        for (int i = 0, j = a.length - 1; i < j; i++, j--) { int t = a[i]; a[i] = a[j]; a[j] = t; }
    }

    private static void reverse(long[] a) {
        for (int i = 0, j = a.length - 1; i < j; i++, j--) { long t = a[i]; a[i] = a[j]; a[j] = t; }
    }

    private static void reverse(double[] a) {
        for (int i = 0, j = a.length - 1; i < j; i++, j--) { double t = a[i]; a[i] = a[j]; a[j] = t; }
    }

    private static void reverse(char[] a) {
        for (int i = 0, j = a.length - 1; i < j; i++, j--) { char t = a[i]; a[i] = a[j]; a[j] = t; }
    }

    private static void reverse(Object[] a) {
        for (int i = 0, j = a.length - 1; i < j; i++, j--) { Object t = a[i]; a[i] = a[j]; a[j] = t; }
    }

    /** Kinds supported by the harness, in declaration order. */
    public static Set<Kind> supportedKinds() {
        return EnumSet.allOf(Kind.class);
    }
}
