package org.dao.doraemon.database.crypto.util;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.ibatis.reflection.DefaultReflectorFactory;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.ReflectorFactory;
import org.apache.ibatis.reflection.factory.DefaultObjectFactory;
import org.apache.ibatis.reflection.factory.ObjectFactory;
import org.apache.ibatis.reflection.wrapper.DefaultObjectWrapperFactory;
import org.apache.ibatis.reflection.wrapper.ObjectWrapperFactory;
import org.dao.doraemon.database.crypto.annotated.Crypto;
import org.dao.doraemon.database.crypto.config.DefaultCryptoServiceConfig;
import org.dao.doraemon.database.crypto.server.DecryptService;
import org.dao.doraemon.database.crypto.server.EncryptService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author wuzhenhong
 * @since 1.0
 */
public final class MetaObjectCryptoUtil {

    private static final Logger LOGGER = LoggerFactory.getLogger(MetaObjectCryptoUtil.class);

    private static final ObjectFactory OBJECT_FACTORY = new DefaultObjectFactory();
    private static final ObjectWrapperFactory OBJECT_WRAPPER_FACTORY = new DefaultObjectWrapperFactory();
    private static final ReflectorFactory REFLECTOR_FACTORY = new DefaultReflectorFactory();
    private static final Map<Class<?>, Object> CACHE = new ConcurrentHashMap<>(16);

    private MetaObjectCryptoUtil() {
        throw new UnsupportedOperationException("do not instance!");
    }

    /**
     * 缓存策略实例. 优先使用容器里的 bean, 没有再反射创建.
     */
    @SuppressWarnings("unchecked")
    public static <T> T getByCache(Class<?> clazz) {
        Object value = CACHE.get(clazz);
        if (Objects.nonNull(value)) {
            return (T) value;
        }
        Object created = CryptoServiceLocator.getBean(clazz);
        if (Objects.isNull(created)) {
            created = OBJECT_FACTORY.create(clazz);
        }
        Object previous = CACHE.putIfAbsent(clazz, created);
        return (T) (Objects.nonNull(previous) ? previous : created);
    }

    public static MetaObject forObject(Object object) {
        return MetaObject.forObject(object, OBJECT_FACTORY, OBJECT_WRAPPER_FACTORY, REFLECTOR_FACTORY);
    }

    public static String encryptNess(Crypto enOrDecryptAnnotation, String value) {
        if (Objects.isNull(value) || Objects.isNull(enOrDecryptAnnotation)) {
            return value;
        }
        if (!enOrDecryptAnnotation.encrypt()) {
            return value;
        }
        Class<? extends EncryptService>[] encryptServerClass = enOrDecryptAnnotation.encryptClass();
        if (Objects.isNull(encryptServerClass) || encryptServerClass.length == 0) {
            if (Objects.isNull(DefaultCryptoServiceConfig.getDefaultEncrypt())) {
                throw new IllegalStateException("默认加密策略不能设置为空！");
            }
            encryptServerClass = new Class[]{DefaultCryptoServiceConfig.getDefaultEncrypt()};
        }
        String encryptedValue = value;
        for (Class<? extends EncryptService> encryptServiceClazz : encryptServerClass) {
            EncryptService encryptService = MetaObjectCryptoUtil.getByCache(encryptServiceClazz);
            encryptedValue = encryptService.encrypt(encryptedValue);
        }
        return encryptedValue;
    }

    public static String decryptNess(Crypto deCryptoAnnotation, String value) {
        if (Objects.isNull(value) || Objects.isNull(deCryptoAnnotation)) {
            return value;
        }
        if (!deCryptoAnnotation.decrypt()) {
            return value;
        }
        Class<? extends DecryptService>[] decryptServerClass = deCryptoAnnotation.decryptClass();
        if (Objects.isNull(decryptServerClass) || decryptServerClass.length == 0) {
            if (Objects.isNull(DefaultCryptoServiceConfig.getDefaultDecrypt())) {
                throw new IllegalStateException("默认解密策略不能设置为空！");
            }
            decryptServerClass = new Class[]{DefaultCryptoServiceConfig.getDefaultDecrypt()};
        }
        if (decryptServerClass.length > 1) {
            // 保持既有语义: 按声明顺序依次解密. encryptClass={A,B} 产生的是 B(A(v)),
            // 因此 decryptClass 必须【反着写】成 {B的逆, A的逆}. 这个约定容易踩错, 显式提醒.
            LOGGER.warn("decryptClass 配置了 {} 层解密, 请确认其顺序是 encryptClass 的逆序, "
                + "否则无法正确还原明文", decryptServerClass.length);
        }
        String decryptedValue = value;
        for (Class<? extends DecryptService> decryptServiceClazz : decryptServerClass) {
            DecryptService decryptService = MetaObjectCryptoUtil.getByCache(decryptServiceClazz);
            try {
                decryptedValue = decryptService.decrypt(decryptedValue);
            } catch (RuntimeException e) {
                if (DefaultCryptoServiceConfig.isDecryptFailureTolerant()) {
                    LOGGER.warn("解密失败, 已按原值返回(容错模式已开启). service={}", decryptServiceClazz.getName(), e);
                    return value;
                }
                throw new IllegalStateException("解密失败, service=" + decryptServiceClazz.getName()
                    + "; 若库中仍存在未加密的历史数据, 可将 "
                    + DefaultCryptoServiceConfig.DECRYPT_FAILURE_TOLERANT + " 配置为 true 以容错", e);
            }
        }
        return decryptedValue;
    }
}
