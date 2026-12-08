package android.util;

import java.util.HashMap;
import java.util.Map;

/** Desktop stand-in with the three methods the SDK's ThreadPool uses. */
public class LongSparseArray<E> {
    private final Map<Long, E> map = new HashMap<>();

    public void put(long key, E value) { map.put(key, value); }
    public void remove(long key) { map.remove(key); }
    public E get(long key, E valueIfKeyNotFound) { return map.containsKey(key) ? map.get(key) : valueIfKeyNotFound; }
    public E get(long key) { return map.get(key); }
}
