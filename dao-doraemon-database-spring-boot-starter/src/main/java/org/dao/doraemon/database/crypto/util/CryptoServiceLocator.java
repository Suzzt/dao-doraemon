package org.dao.doraemon.database.crypto.util;

import java.util.Objects;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 打通 Spring 容器, 让使用方自定义的加解密策略可以是一个真正的 bean.
 * <p>
 * 原实现一律用 {@code ObjectFactory.create(clazz)} 反射 new 实例, 导致使用方自定义的
 * EncryptService 即使注册成 Spring bean 也不会被用到, 更无法注入密钥管理/KMS 客户端 ——
 * 这也是"密钥没地方安全注入"的根因.
 *
 * @author wuzhenhong
 * @since 1.0
 */
public class CryptoServiceLocator implements ApplicationContextAware {

    private static final Logger LOGGER = LoggerFactory.getLogger(CryptoServiceLocator.class);

    private static volatile ApplicationContext applicationContext;

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        CryptoServiceLocator.applicationContext = applicationContext;
    }

    /**
     * 优先从容器里取, 取不到返回 null 由调用方回退到反射创建.
     */
    public static <T> T getBean(Class<T> type) {
        ApplicationContext context = CryptoServiceLocator.applicationContext;
        if (Objects.isNull(context)) {
            return null;
        }
        try {
            return context.getBeanProvider(type).getIfAvailable();
        } catch (Exception e) {
            // 容器里有多个同类型 bean 等情况, 不阻断主流程, 回退到反射创建
            LOGGER.debug("从容器获取 {} 失败, 回退到反射创建", type.getName(), e);
            return null;
        }
    }
}
