public class InfiniteLoop {
    public static long solve(int[] arr) {
        long counter = 0;
        while (true) {
            counter += arr.length;
        }
    }
}
