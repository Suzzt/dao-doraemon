package org.dao.doraemon.database.crypto.util;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.dao.doraemon.database.crypto.annotated.Crypto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 方法参数加密的公共逻辑.
 * <p>
 * {@code CryptoAspect} 与 {@code ConfigMapperBeanPostProcessor} 原先各写了一份逐行雷同的
 * 参数遍历加密代码, 这里统一收口, 并把「哪些参数需要加密」按 Method 缓存下来,
 * 避免每次调用都做 {@code getParameters()} + 注解查找.
 *
 * @author wuzhenhong
 * @since 1.0
 */
public final class ParameterCryptoUtil {

    private static final Logger LOGGER = LoggerFactory.getLogger(ParameterCryptoUtil.class);

    private static final Crypto[] NONE = new Crypto[0];

    /**
     * Method -> 与参数一一对应的注解数组(未标注的位置为 null); 无任何标注时为 {@link #NONE}
     */
    private static final Map<Method, Crypto[]> METHOD_CACHE = new ConcurrentHashMap<>();

    private ParameterCryptoUtil() {
        throw new UnsupportedOperationException("do not instance!");
    }

    /**
     * 把方法参数中标了 {@link Crypto} 的 String 就地替换成密文.
     */
    public static void encryptArgs(Method method, Object[] args) {
        if (Objects.isNull(args) || args.length == 0) {
            return;
        }
        Crypto[] annotations = ParameterCryptoUtil.resolve(method);
        for (int index = 0; index < annotations.length && index < args.length; index++) {
            Crypto crypto = annotations[index];
            if (Objects.isNull(crypto)) {
                continue;
            }
            Object value = args[index];
            if (value instanceof String) {
                args[index] = MetaObjectCryptoUtil.encryptNess(crypto, (String) value);
            } else if (Objects.nonNull(value)) {
                // 标在非 String 参数上是静默失效的高发误用, 明确提示
                LOGGER.warn("@Crypto 只支持 String 参数, 标在 {} 类型上不会生效. method={}, 第 {} 个参数",
                    value.getClass().getSimpleName(), method, index + 1);
            }
        }
    }

    /**
     * 接口中是否存在需要加密的参数. 用于跳过完全不需要代理的 mapper.
     */
    public static boolean hasCryptoParameter(Class<?> type) {
        for (Method method : type.getMethods()) {
            if (ParameterCryptoUtil.resolve(method).length > 0) {
                return true;
            }
        }
        return false;
    }

    private static Crypto[] resolve(Method method) {
        return METHOD_CACHE.computeIfAbsent(method, key -> {
            Parameter[] parameters = key.getParameters();
            Crypto[] annotations = new Crypto[parameters.length];
            boolean any = false;
            for (int index = 0; index < parameters.length; index++) {
                annotations[index] = parameters[index].getAnnotation(Crypto.class);
                if (Objects.nonNull(annotations[index])) {
                    any = true;
                }
            }
            return any ? annotations : NONE;
        });
    }
}
