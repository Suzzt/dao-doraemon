package org.dao.doraemon.database.crypto.util;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.dao.doraemon.database.crypto.annotated.Crypto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 字段解析与缓存.
 * <p>
 * 字段上有没有 {@link Crypto} 注解是类的静态信息, 这里按 Class 缓存一次即可, 避免每行结果
 * 都重新 {@code getDeclaredFields()} 并对每个无关字段做反射读写.
 *
 * @author wuzhenhong
 * @since 1.0
 */
public final class FieldReflectorUtil {

    private static final Logger LOGGER = LoggerFactory.getLogger(FieldReflectorUtil.class);

    /**
     * Class -> 需要处理的字段. 只保留「标了 @Crypto 的」和「可能嵌套 @Crypto 的复合类型」两类,
     * 完全无关的类缓存为空列表, 后续直接短路.
     */
    private static final Map<Class<?>, List<Field>> FIELD_CACHE = new ConcurrentHashMap<>();

    private static final List<Field> NONE = Collections.emptyList();

    private FieldReflectorUtil() {
        throw new UnsupportedOperationException("do not instance!");
    }

    public static List<Field> reflectFields(Object parameter) {
        if (Objects.isNull(parameter)) {
            return NONE;
        }
        return FieldReflectorUtil.reflectFields(parameter.getClass());
    }

    public static List<Field> reflectFields(Class<?> clazz) {
        if (Objects.isNull(clazz) || FieldReflectorUtil.isJdkType(clazz)) {
            return NONE;
        }
        return FIELD_CACHE.computeIfAbsent(clazz, FieldReflectorUtil::resolveFields);
    }

    /**
     * JDK 自带类型一律不反射进去.
     * <p>
     * 原实现只排除了 {@code java.lang} 包和一个 17 元素的白名单, 导致 {@code java.util.Date}、
     * {@code java.sql.Timestamp} 这类最常见的实体字段被当成普通 java bean, 一路递归进
     * {@code sun.util.calendar.BaseCalendar$Date} 做大量无意义的反射读写
     * (在 JDK9+ 上还会直接抛 InaccessibleObjectException).
     */
    private static boolean isJdkType(Class<?> clazz) {
        if (clazz.isPrimitive() || clazz.isEnum() || clazz.isAnnotation()) {
            return true;
        }
        // bootstrap classloader 加载的都是 JDK 核心类
        if (Objects.isNull(clazz.getClassLoader())) {
            return true;
        }
        String name = clazz.getName();
        return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("sun.")
            || name.startsWith("com.sun.") || name.startsWith("jdk.");
    }

    private static List<Field> resolveFields(Class<?> clazz) {
        List<Field> fieldList = new ArrayList<>();
        for (Class<?> current = clazz;
            Objects.nonNull(current) && current != Object.class && !FieldReflectorUtil.isJdkType(current);
            current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                boolean annotated = field.isAnnotationPresent(Crypto.class);
                if (Modifier.isStatic(modifiers) || Modifier.isFinal(modifiers)) {
                    if (annotated) {
                        // 加解密要回写字段, static/final 字段无法处理, 明确告知而不是静默忽略
                        LOGGER.warn("@Crypto 标在 static/final 字段上不会生效, 已忽略: {}", field);
                    }
                    continue;
                }
                if (annotated && field.getType() != String.class && field.getType() != Object.class) {
                    // 只有 String 字段能加解密; 标在 List<String>、bean 等类型上是静默失效的高发误用
                    LOGGER.warn("@Crypto 只支持 String 字段, 标在 {} 类型上不会生效: {}",
                        field.getType().getSimpleName(), field);
                }
                if (!FieldReflectorUtil.isCandidate(field, annotated)) {
                    continue;
                }
                field.setAccessible(true);
                fieldList.add(field);
            }
        }
        return fieldList.isEmpty() ? NONE : Collections.unmodifiableList(fieldList);
    }

    /**
     * 判断一个字段是否值得在运行期访问: 自身标了注解, 或者类型上可能嵌套标了注解的字段.
     */
    private static boolean isCandidate(Field field, boolean annotated) {
        if (annotated) {
            return true;
        }
        Class<?> type = field.getType();
        if (type.isPrimitive() || type.isEnum()) {
            return false;
        }
        // 容器类型需要继续递归到元素
        if (type.isArray() || Iterable.class.isAssignableFrom(type) || Map.class.isAssignableFrom(type)) {
            return true;
        }
        // 声明类型是 Object 或接口时, 运行期可能是任意 bean, 必须保留
        if (type == Object.class || type.isInterface()) {
            return true;
        }
        return !FieldReflectorUtil.isJdkType(type);
    }
}
