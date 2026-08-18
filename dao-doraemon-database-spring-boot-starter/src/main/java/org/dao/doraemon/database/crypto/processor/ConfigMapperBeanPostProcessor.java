package org.dao.doraemon.database.crypto.processor;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Objects;
import org.dao.doraemon.database.crypto.util.ParameterCryptoUtil;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 给存在 {@code @Crypto} 参数的 mapper 套一层代理, 把查询条件加密后再传给 mybatis
 * (库里存的是密文, 等值查询必须拿密文去比).
 *
 * @author wuzhenhong
 * @since 1.0
 */
public class ConfigMapperBeanPostProcessor implements BeanPostProcessor, ApplicationContextAware {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigMapperBeanPostProcessor.class);

    private ApplicationContext applicationContext;

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        // 不处理 FactoryBean
        boolean isFactoryDereference = BeanFactoryUtils.isFactoryDereference(beanName);
        if (isFactoryDereference) {
            return bean;
        }
        if (bean instanceof FactoryBean) {
            return bean;
        }
        // 判断是否存在 beanDefinition，像那种在直接在 xml 配置属性为className是没有 beanDefinition 的
        boolean exists = this.applicationContext.containsBeanDefinition(beanName);
        if (!exists) {
            return bean;
        }
        // 判断对应的工厂bean类型是否是  MapperFactoryBean
        String factoryBeanName = BeanFactory.FACTORY_BEAN_PREFIX + beanName;
        boolean match = this.applicationContext.isTypeMatch(factoryBeanName, MapperFactoryBean.class);
        if (!match) {
            return bean;
        }
        // 获取 MapperFactoryBean 对象
        MapperFactoryBean<?> mapperFactoryBean = this.applicationContext.getBean(factoryBeanName,
            MapperFactoryBean.class);
        Class<?> mapperInterface = mapperFactoryBean.getObjectType();
        if (Objects.isNull(mapperInterface)) {
            LOGGER.debug("无法确定 {} 的 mapper 接口类型, 跳过代理", beanName);
            return bean;
        }
        // 没有任何 @Crypto 参数的 mapper 不需要代理 —— 原实现对所有 mapper 无差别套一层代理,
        // 既有运行期开销, 也放大了下面异常解包问题的影响面.
        if (!ParameterCryptoUtil.hasCryptoParameter(mapperInterface)) {
            return bean;
        }
        LOGGER.debug("为 mapper {} 启用参数加密代理", mapperInterface.getName());
        return Proxy.newProxyInstance(bean.getClass().getClassLoader(), new Class[]{mapperInterface},
            (proxy, method, args) -> {
                ParameterCryptoUtil.encryptArgs(method, args);
                try {
                    return method.invoke(bean, args);
                } catch (InvocationTargetException e) {
                    // 必须解包: 否则 mapper 抛出的 DuplicateKeyException 等会被包成
                    // InvocationTargetException(对外表现为 UndeclaredThrowableException),
                    // 业务层所有 catch (DataAccessException) 全部失效.
                    throw e.getTargetException();
                }
            });
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }
}
