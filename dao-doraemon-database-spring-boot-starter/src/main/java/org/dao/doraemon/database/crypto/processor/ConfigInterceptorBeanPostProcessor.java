package org.dao.doraemon.database.crypto.processor;

import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.dao.doraemon.database.crypto.config.DefaultCryptoServiceConfig;
import org.dao.doraemon.database.crypto.interceptor.FieldDecryptInterceptor;
import org.dao.doraemon.database.crypto.interceptor.FieldEncryptInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * @author wuzhenhong
 * @since 1.0
 */
public class ConfigInterceptorBeanPostProcessor implements BeanPostProcessor {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigInterceptorBeanPostProcessor.class);

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof SqlSessionFactory) {
            // 会进入该方法的入口
            // org.springframework.beans.factory.support.FactoryBeanRegistrySupport.getObjectFromFactoryBean
            // 多数据源下会有多个 SqlSessionFactory, loadDefaultCrypto 内部已保证只执行一次
            DefaultCryptoServiceConfig.loadDefaultCrypto();
            SqlSessionFactory sqlSessionFactory = (SqlSessionFactory) bean;
            Configuration configuration = sqlSessionFactory.getConfiguration();
            configuration.addInterceptor(new FieldEncryptInterceptor());
            configuration.addInterceptor(new FieldDecryptInterceptor());
            LOGGER.info("字段加解密拦截器已注册到 SqlSessionFactory[{}]", beanName);
        }
        return bean;
    }
}
