package org.dao.doraemon.database.crypto.interceptor;

import java.lang.reflect.Field;
import java.sql.Statement;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.apache.ibatis.executor.resultset.ResultSetHandler;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.reflection.MetaObject;
import org.dao.doraemon.database.crypto.annotated.Crypto;
import org.dao.doraemon.database.crypto.constant.MybatisFieldNameCons;
import org.dao.doraemon.database.crypto.util.FieldReflectorUtil;
import org.dao.doraemon.database.crypto.util.MetaObjectCryptoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * mybatis解密拦截器
 *
 * @author wuzhenhong
 * @since 1.0
 */
@Intercepts({@Signature(type = ResultSetHandler.class, method = "handleResultSets", args = {
    Statement.class})})
public class FieldDecryptInterceptor implements Interceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(FieldDecryptInterceptor.class);

    /**
     * 解开 mybatis Plugin 代理链的最大层数, 防止异常结构下死循环
     */
    private static final int MAX_UNWRAP_DEPTH = 10;

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        Object returnVal = invocation.proceed();
        MappedStatement mappedStatement = this.resolveMappedStatement(invocation.getTarget());
        if (Objects.isNull(mappedStatement)) {
            return returnVal;
        }
        // 只处理查询语句
        if (SqlCommandType.SELECT == mappedStatement.getSqlCommandType()) {
            Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
            this.doDecrypt(returnVal, null, visited);
        }
        return returnVal;
    }

    /**
     * 取 MappedStatement.
     * <p>
     * 当有其它 mybatis 插件也包装了 ResultSetHandler 时, {@code invocation.getTarget()} 拿到的
     * 可能是别人的 Plugin 代理, 上面没有 mappedStatement 字段. 这里逐层解开代理链再取.
     */
    private MappedStatement resolveMappedStatement(Object target) {
        if (Objects.isNull(target)) {
            return null;
        }
        // 绝大多数情况下 target 就是 DefaultResultSetHandler, 直接取到即可
        MetaObject metaObject = MetaObjectCryptoUtil.forObject(target);
        if (metaObject.hasGetter(MybatisFieldNameCons.MAPPED_STATEMENT)) {
            return (MappedStatement) metaObject.getValue(MybatisFieldNameCons.MAPPED_STATEMENT);
        }
        // 走到这里说明被其它 mybatis 插件包装过, 需要解开代理链.
        // 解包要读 java.lang.reflect.Proxy 的私有字段, 在 JDK9+ 的模块化限制下可能失败,
        // 因此整段都要兜住 —— 解析不出来最多跳过解密, 绝不能打断使用方的查询.
        try {
            return this.unwrapMappedStatement(target);
        } catch (RuntimeException e) {
            LOGGER.warn("解开 mybatis 插件代理链失败, 本次结果跳过解密(密文将原样返回). target={}",
                target.getClass().getName(), e);
            return null;
        }
    }

    private MappedStatement unwrapMappedStatement(Object target) {
        Object current = target;
        for (int depth = 0; depth < MAX_UNWRAP_DEPTH && Objects.nonNull(current); depth++) {
            MetaObject metaObject = MetaObjectCryptoUtil.forObject(current);
            if (metaObject.hasGetter(MybatisFieldNameCons.MAPPED_STATEMENT)) {
                return (MappedStatement) metaObject.getValue(MybatisFieldNameCons.MAPPED_STATEMENT);
            }
            if (!metaObject.hasGetter(MybatisFieldNameCons.PLUGIN_HANDLER)) {
                break;
            }
            Object handler = metaObject.getValue(MybatisFieldNameCons.PLUGIN_HANDLER);
            if (Objects.isNull(handler)) {
                break;
            }
            MetaObject handlerMeta = MetaObjectCryptoUtil.forObject(handler);
            if (!handlerMeta.hasGetter(MybatisFieldNameCons.PLUGIN_TARGET)) {
                break;
            }
            current = handlerMeta.getValue(MybatisFieldNameCons.PLUGIN_TARGET);
        }
        LOGGER.warn("未能从 {} 上解析出 MappedStatement, 本次结果跳过解密(密文将原样返回)",
            target.getClass().getName());
        return null;
    }

    private Object doDecrypt(Object value, Field field, Set<Object> visited) {
        if (Objects.isNull(value)) {
            return null;
        }
        Class<?> clazz = value.getClass();
        // String 不加入 visited: 字符串常量会复用同一实例, 否则同值字段会被误跳过
        if (String.class == clazz) {
            return this.decryptNess((String) value, field);
        }
        if (!visited.add(value)) {
            // 同一实例被多行结果共享时, 原实现会重复解密, 第二次必然失败并炸掉整条查询
            return value;
        }
        if (clazz.isArray()) {
            // 基本类型数组不能强转成 Object[]
            if (!clazz.getComponentType().isPrimitive()) {
                for (Object item : (Object[]) value) {
                    this.doDecrypt(item, null, visited);
                }
            }
        } else if (value instanceof Iterable) {
            for (Object item : (Iterable<?>) value) {
                this.doDecrypt(item, null, visited);
            }
        } else if (value instanceof Map) {
            for (Object item : ((Map<?, ?>) value).values()) {
                this.doDecrypt(item, null, visited);
            }
        } else {
            this.processBean(value, visited);
        }
        return value;
    }

    private void processBean(Object bean, Set<Object> visited) {
        for (Field field : FieldReflectorUtil.reflectFields(bean)) {
            try {
                Object fieldValue = field.get(bean);
                if (Objects.isNull(fieldValue)) {
                    continue;
                }
                Object newValue = this.doDecrypt(fieldValue, field, visited);
                if (newValue != fieldValue) {
                    field.set(bean, newValue);
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("解密时字段不可访问: " + field, e);
            }
        }
    }

    private Object decryptNess(String value, Field field) {
        if (Objects.isNull(field)) {
            return value;
        }
        Crypto crypto = field.getAnnotation(Crypto.class);
        if (Objects.isNull(crypto)) {
            return value;
        }
        return MetaObjectCryptoUtil.decryptNess(crypto, value);
    }
}
