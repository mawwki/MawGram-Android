import org.telegram.messenger.LruCache;
import java.util.ArrayList;
import java.util.Arrays;

public final class MawSmartLruTest {
    public static void main(String[] args) {
        ArrayList<String> removed = new ArrayList<>();
        LruCache<Integer> cache = new LruCache<Integer>(20) {
            protected int sizeOf(String key, Integer size) { return size; }
            protected void entryRemoved(boolean evicted, String key, Integer size, Integer replacement) {
                if (evicted) removed.add(key);
            }
        };
        cache.put("pinned@1", 5);
        cache.put("recent@a", 2);
        cache.put("old@1", 3);
        cache.put("old@2", 3);
        cache.put("playing", 4);
        assert cache.get("recent@a") == 2;
        assert cache.trimUnused(7, 1, (key, value) -> key.startsWith("pinned") || key.equals("playing"));
        assert removed.equals(Arrays.asList("old@1"));
        assert cache.getFilterKeys("old").equals(Arrays.asList("2"));
        assert !cache.trimUnused(9, 8, (key, value) -> key.startsWith("pinned") || key.equals("playing"));
        assert cache.size() == 9 && cache.getFilterKeys("old") == null;
        assert removed.equals(Arrays.asList("old@1", "old@2", "recent@a"));
        assert !cache.trimUnused(0, 8, (key,value) -> true);
        assert cache.size() == 9;
        cache.evictAll();
        assert cache.size() == 0 && cache.getFilterKeys("pinned") == null;
        cache.put("a", 3);
        cache.put("b", 17);
        cache.put("c", 10);
        assert cache.size() == 10 && cache.contains("c");
        System.out.println("MawSmartLruTest OK: bounded eviction, recency, active references, filter index, legacy insert");
    }
}
