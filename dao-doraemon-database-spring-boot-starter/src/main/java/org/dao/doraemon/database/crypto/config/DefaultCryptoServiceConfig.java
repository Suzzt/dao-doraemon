package org.dao.doraemon.database.crypto.config;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import org.dao.doraemon.database.crypto.server.DecryptService;
import org.dao.doraemon.database.crypto.server.EncryptService;
import org.dao.doraemon.database.crypto.server.impl.DefaultDecryptService;
import org.dao.doraemon.database.crypto.server.impl.DefaultEncryptService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.ClassUtils;

/**
 * 默认加解密策略与密钥配置.
 * <p>
 * 支持的配置来源(优先级由高到低): JVM 系统属性、环境变量、classpath 下的
 * {@code default_crypt.properties}.
 *
 * @author wuzhenhong
 * @since 1.0
 */
public class DefaultCryptoServiceConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultCryptoServiceConfig.class);

    private static final String CONFIG_NAME = "default_crypt.properties";
    private static final String DEFAULT_ENCRYPT_NAME = "defaultEncryptService";
    private static final String DEFAULT_DECRYPT_NAME = "defaultDecryptService";

    /**
     * AES 密钥配置项. 系统属性 {@code -Ddao.doraemon.crypto.aes.key=...},
     * 环境变量 {@code DAO_DORAEMON_CRYPTO_AES_KEY}, 或配置文件中的同名 key.
     */
    public static final String AES_KEY = "dao.doraemon.crypto.aes.key";
    /**
     * 解密失败是否容错. 开启后解密失败只记 warn 并返回原值, 用于存量明文数据与
     * 新增密文数据共存的灰度期. 默认 false, 保持原有的快速失败行为.
     */
    public static final String DECRYPT_FAILURE_TOLERANT = "dao.doraemon.crypto.decrypt-failure-tolerant";

    /**
     * 仅用于本地演示的内置密钥, 生产环境必须通过配置覆盖.
     */
    private static final String DEMO_AES_KEY = "adefgtuigyt11111";

    private static final AtomicBoolean LOADED = new AtomicBoolean(false);
    private static final Properties PROPERTIES = new Properties();

    private static Class<? extends EncryptService> defaultEncrypt = DefaultEncryptService.class;
    private static Class<? extends DecryptService> defaultDecrypt = DefaultDecryptService.class;
    private static volatile String aesKey;
    private static volatile Boolean decryptFailureTolerant;

    public static Class<? extends EncryptService> getDefaultEncrypt() {
        return defaultEncrypt;
    }

    public static Class<? extends DecryptService> getDefaultDecrypt() {
        return defaultDecrypt;
    }

    /**
     * 多数据源场景下会有多个 SqlSessionFactory, 这里保证只加载一次.
     */
    public static void loadDefaultCrypto() {
        if (!LOADED.compareAndSet(false, true)) {
            return;
        }
        DefaultCryptoServiceConfig.loadProperties();
        DefaultCryptoServiceConfig.defaultEncrypt = DefaultCryptoServiceConfig.resolveServiceClass(
            DEFAULT_ENCRYPT_NAME, EncryptService.class, DefaultCryptoServiceConfig.defaultEncrypt);
        DefaultCryptoServiceConfig.defaultDecrypt = DefaultCryptoServiceConfig.resolveServiceClass(
            DEFAULT_DECRYPT_NAME, DecryptService.class, DefaultCryptoServiceConfig.defaultDecrypt);
    }

    private static void loadProperties() {
        // 注意: ClassLoader.getResource 的路径【不能】以 "/" 开头(那是 Class.getResource 的语义),
        // 且 classpath 资源分隔符与 File.separator 无关. 原实现两者都犯了, 配置文件从未被加载过.
        URL url = DefaultCryptoServiceConfig.class.getClassLoader().getResource(CONFIG_NAME);
        if (Objects.isNull(url)) {
            LOGGER.debug("未找到 {}, 使用默认加解密配置", CONFIG_NAME);
            return;
        }
        try (InputStream inputStream = url.openStream()) {
            PROPERTIES.load(inputStream);
            LOGGER.info("已加载加解密配置: {}", url);
        } catch (IOException e) {
            throw new IllegalStateException("加载 " + CONFIG_NAME + " 失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> Class<? extends T> resolveServiceClass(String propertyName, Class<T> serviceType,
        Class<? extends T> fallback) {
        String className = PROPERTIES.getProperty(propertyName);
        if (Objects.isNull(className) || className.trim().isEmpty()) {
            return fallback;
        }
        className = className.trim();
        try {
            Class<?> clazz = ClassUtils.forName(className, DefaultCryptoServiceConfig.class.getClassLoader());
            if (!serviceType.isAssignableFrom(clazz)) {
                throw new IllegalStateException(
                    String.format("className -> %s 未实现%s", className, serviceType.getName()));
            }
            return (Class<? extends T>) clazz;
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("配置的类不存在: " + className, e);
        }
    }

    /**
     * AES 密钥. 未配置时回退到内置演示密钥并打出告警 —— 内置密钥是公开在源码里的,
     * 用它加密等于没有加密.
     */
    public static String getAesKey() {
        String key = aesKey;
        if (Objects.nonNull(key)) {
            return key;
        }
        synchronized (DefaultCryptoServiceConfig.class) {
            if (Objects.nonNull(aesKey)) {
                return aesKey;
            }
            // getAesKey 可能在 loadDefaultCrypto 之前被调用, 这里确保配置已就绪
            DefaultCryptoServiceConfig.loadDefaultCrypto();
            String resolved = DefaultCryptoServiceConfig.readSetting(AES_KEY);
            if (Objects.isNull(resolved) || resolved.trim().isEmpty()) {
                LOGGER.warn("=========================================================================");
                LOGGER.warn("未配置 {}, 正在使用【内置演示密钥】。", AES_KEY);
                LOGGER.warn("该密钥以明文形式公开在本组件源码中, 任何人都能解开你的数据, 生产环境必须覆盖:");
                LOGGER.warn("  -D{}=<16 位密钥>  或  环境变量 {}", AES_KEY,
                    DefaultCryptoServiceConfig.toEnvName(AES_KEY));
                LOGGER.warn("=========================================================================");
                resolved = DEMO_AES_KEY;
            }
            resolved = resolved.trim();
            if (resolved.getBytes(java.nio.charset.StandardCharsets.UTF_8).length != 16) {
                throw new IllegalStateException(
                    "AES-128 密钥必须是 16 字节, 当前配置为 " + resolved.length() + " 个字符");
            }
            aesKey = resolved;
            return aesKey;
        }
    }

    public static boolean isDecryptFailureTolerant() {
        Boolean tolerant = decryptFailureTolerant;
        if (Objects.nonNull(tolerant)) {
            return tolerant;
        }
        DefaultCryptoServiceConfig.loadDefaultCrypto();
        String value = DefaultCryptoServiceConfig.readSetting(DECRYPT_FAILURE_TOLERANT);
        tolerant = Boolean.parseBoolean(value);
        decryptFailureTolerant = tolerant;
        return tolerant;
    }

    /**
     * 系统属性 > 环境变量 > 配置文件
     */
    private static String readSetting(String name) {
        String value = System.getProperty(name);
        if (Objects.nonNull(value) && !value.trim().isEmpty()) {
            return value;
        }
        value = System.getenv(DefaultCryptoServiceConfig.toEnvName(name));
        if (Objects.nonNull(value) && !value.trim().isEmpty()) {
            return value;
        }
        return PROPERTIES.getProperty(name);
    }

    private static String toEnvName(String name) {
        return name.replace('.', '_').replace('-', '_').toUpperCase();
    }
}
