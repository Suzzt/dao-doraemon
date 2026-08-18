package org.dao.doraemon.database.crypto.util;

import java.util.List;
import org.dao.doraemon.database.crypto.bo.FieldEncryptSnapshot;

/**
 * @author wuzhenhong
 * @since 1.0
 * @deprecated 加密快照已改为随调用栈显式传递, 本类不再被使用.
 * 原先借 ThreadLocal 传递快照时, 一旦加密中途抛异常, finally 里清掉 ThreadLocal 就会丢失快照,
 * 已加密的字段将永久停留在密文态. 保留本类仅为兼容, 后续版本会移除.
 */
@Deprecated
public final class ThreadLocalUtil {

    private static final ThreadLocal<List<FieldEncryptSnapshot>>
        THREAD_LOCAL = new ThreadLocal<>();

    private ThreadLocalUtil() {
        throw new RuntimeException("do not instance!");
    }

    public static void set(List<FieldEncryptSnapshot> list) {
        THREAD_LOCAL.set(list);
    }

    public static List<FieldEncryptSnapshot> get() {
        return THREAD_LOCAL.get();
    }

    public static void remove() {
        THREAD_LOCAL.remove();
    }
}
