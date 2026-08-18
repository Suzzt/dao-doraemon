package org.dao.doraemon.database.crypto.config;

import org.apache.ibatis.session.SqlSessionFactory;
import org.dao.doraemon.database.crypto.aspect.CryptoAspect;
import org.dao.doraemon.database.crypto.processor.ConfigInterceptorBeanPostProcessor;
import org.dao.doraemon.database.crypto.processor.ConfigMapperBeanPostProcessor;
import org.dao.doraemon.database.crypto.util.CryptoServiceLocator;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 当加解密插件是通过jar包利用springboot的自动装配的提供方式时，不修改原项目中的 SqlSessionFactory 配置，
 * 那么可以通过以下方式动态加入
 * <p>
 * 本组件的依赖均为 provided(不会传递给使用方), 因此这里必须用 {@code @ConditionalOnClass} 兜住 ——
 * 否则使用方项目中缺少 mybatis 时, BeanPostProcessor 连类都加载不了, 而 BPP 对容器里
 * 每一个 bean 都会被调用, 等于启动直接失败.
 * <p>
 * 可通过 {@code dao.doraemon.crypto.enabled=false} 整体关闭.
 *
 * @author wuzhenhong
 * @since 1.0
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({SqlSessionFactory.class, MapperFactoryBean.class})
@ConditionalOnProperty(prefix = "dao.doraemon.crypto", name = "enabled", matchIfMissing = true)
public class AutoMybatisCryptoSpringConfig {

    /**
     * 打通容器, 让使用方自定义的加解密策略可以作为 bean 注入依赖(如 KMS 客户端)
     */
    @Bean
    @ConditionalOnMissingBean
    public CryptoServiceLocator cryptoServiceLocator() {
        return new CryptoServiceLocator();
    }

    /**
     * BeanPostProcessor 必须用 static @Bean 方法声明, 否则会导致本配置类及其依赖过早初始化,
     * 触发 "not eligible for getting processed by all BeanPostProcessors" 警告.
     */
    @Bean
    public static ConfigInterceptorBeanPostProcessor configInterceptorBeanPostProcessor() {
        return new ConfigInterceptorBeanPostProcessor();
    }

    @Bean
    public static ConfigMapperBeanPostProcessor configMapperBeanPostProcessor() {
        return new ConfigMapperBeanPostProcessor();
    }

    /**
     * 切面只在使用方引入了 aspectj 时才注册.
     * <p>
     * 缺少 aspectj 时原实现不会报错, 但 {@code @CryptoNecessary} 会【静默失效】——
     * 使用方以为参数加密了其实没有, 这比启动失败更危险. 这里显式条件化, 缺依赖时不注册,
     * 配合下面的日志让问题可见.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.aspectj.lang.annotation.Aspect")
    protected static class CryptoAspectConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public CryptoAspect cryptoAspect() {
            return new CryptoAspect();
        }
    }
}
