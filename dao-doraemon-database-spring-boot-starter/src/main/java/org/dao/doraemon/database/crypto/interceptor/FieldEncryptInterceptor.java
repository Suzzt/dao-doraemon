package org.dao.doraemon.database.crypto.interceptor;

import java.lang.reflect.Field;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.apache.ibatis.executor.parameter.ParameterHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.dao.doraemon.database.crypto.annotated.Crypto;
import org.dao.doraemon.database.crypto.bo.FieldEncryptSnapshot;
import org.dao.doraemon.database.crypto.util.FieldReflectorUtil;
import org.dao.doraemon.database.crypto.util.MetaObjectCryptoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * mybatis 加密拦截器.
 * <p>
 * 工作方式: 在 {@code setParameters} 之前把参数对象里标了 {@link Crypto} 的 String 字段
 * 原地改写成密文, 让 mybatis 把密文写入 PreparedStatement, 随后立刻按快照还原成明文,
 * 使调用方的业务对象不受影响.
 *
 * @author wuzhenhong
 * @since 1.0
 */
@Intercepts({@Signature(type = ParameterHandler.class, method = "setParameters", args = {
    PreparedStatement.class})})
public class FieldEncryptInterceptor implements Interceptor {

    private static final Logger LOGGER = LoggerFactory.getLogger(FieldEncryptInterceptor.class);

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        ParameterHandler parameterHandler = (ParameterHandler) invocation.getTarget();
        Object parameter = parameterHandler.getParameterObject();

        // 快照随调用栈传递, 不再借助 ThreadLocal ——
        // 原实现在 execEncrypt 抛异常时 finally 里只清了 ThreadLocal, 快照丢失,
        // 已加密的字段会永久停留在密文态.
        List<FieldEncryptSnapshot> snapshots = new ArrayList<>();
        try {
            this.execEncrypt(parameter, snapshots);
            return invocation.proceed();
        } finally {
            // 无论加密过程还是 setParameters 是否抛异常, 都必须还原业务对象
            this.restore(snapshots);
        }
    }

    private void restore(List<FieldEncryptSnapshot> snapshots) {
        // 逆序还原: 即便同一字段意外产生多条快照, 最终也能回到最初的明文
        for (int i = snapshots.size() - 1; i >= 0; i--) {
            FieldEncryptSnapshot snapshot = snapshots.get(i);
            try {
                snapshot.getField().set(snapshot.getContainBean(), snapshot.getOrigin());
            } catch (Exception e) {
                // 还原处于 finally 中, 抛出会掩盖真正的业务异常, 只记录
                LOGGER.error("加密字段还原失败, 该对象可能残留密文. field={}", snapshot.getField(), e);
            }
        }
    }

    private void execEncrypt(Object parameter, List<FieldEncryptSnapshot> snapshots) {
        if (Objects.isNull(parameter)) {
            return;
        }
        // identity 语义的已访问集合: 同一实例只处理一次.
        // 不能用普通 HashSet —— Lombok @Data 生成的 equals 会把内容相同的两个不同实例
        // 判成同一个, 导致漏加密.
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        if (parameter instanceof Map) {
            // mybatis 的 ParamMap 里同一个对象会以 param1/arg0/具名 key 重复出现, 靠 visited 去重
            for (Object item : ((Map<?, ?>) parameter).values()) {
                this.doEncrypt(item, null, null, visited, snapshots);
            }
        } else {
            this.doEncrypt(parameter, null, null, visited, snapshots);
        }
    }

    /**
     * @return 该位置最终应持有的值(String 字段可能被替换成密文, 其余原样返回)
     */
    private Object doEncrypt(Object value, Field field, Object containBean, Set<Object> visited,
        List<FieldEncryptSnapshot> snapshots) {
        if (Objects.isNull(value)) {
            return null;
        }
        Class<?> clazz = value.getClass();
        // String 必须在 visited 判断之前处理: 字符串常量会被 JVM 复用同一实例,
        // 若把它加入 visited, 后续同值字段就会被误跳过.
        if (String.class == clazz) {
            return this.encryptNess((String) value, field, containBean, snapshots);
        }
        if (!visited.add(value)) {
            // 共享引用(如多条记录共用同一个部门对象)在这里被拦住.
            // 原实现没有这层防护, 同一字段会被反复加密, 写进库的是多重密文,
            // 而读取侧只解一次 —— 数据在正常路径上再也取不回来.
            return value;
        }
        if (clazz.isArray()) {
            // 原实现直接 (Object[]) 强转, 遇到 byte[]/int[] 这类基本类型数组会 ClassCastException
            if (!clazz.getComponentType().isPrimitive()) {
                for (Object item : (Object[]) value) {
                    this.doEncrypt(item, null, null, visited, snapshots);
                }
            }
        } else if (value instanceof Iterable) {
            for (Object item : (Iterable<?>) value) {
                this.doEncrypt(item, null, null, visited, snapshots);
            }
        } else if (value instanceof Map) {
            for (Object item : ((Map<?, ?>) value).values()) {
                this.doEncrypt(item, null, null, visited, snapshots);
            }
        } else {
            this.processBean(value, visited, snapshots);
        }
        return value;
    }

    private void processBean(Object bean, Set<Object> visited, List<FieldEncryptSnapshot> snapshots) {
        for (Field field : FieldReflectorUtil.reflectFields(bean)) {
            try {
                Object fieldValue = field.get(bean);
                if (Objects.isNull(fieldValue)) {
                    continue;
                }
                Object newValue = this.doEncrypt(fieldValue, field, bean, visited, snapshots);
                // 仅在值真正变化时回写, 避免对每个字段做无意义的 set
                if (newValue != fieldValue) {
                    field.set(bean, newValue);
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("加密时字段不可访问: " + field, e);
            }
        }
    }

    private Object encryptNess(String value, Field field, Object containBean,
        List<FieldEncryptSnapshot> snapshots) {
        if (Objects.isNull(field) || Objects.isNull(containBean)) {
            return value;
        }
        Crypto crypto = field.getAnnotation(Crypto.class);
        if (Objects.isNull(crypto)) {
            return value;
        }
        String encryptedValue = MetaObjectCryptoUtil.encryptNess(crypto, value);
        if (Objects.equals(encryptedValue, value)) {
            // encrypt=false 等情况下没有发生改写, 不需要快照
            return value;
        }
        FieldEncryptSnapshot snapshot = new FieldEncryptSnapshot();
        snapshot.setContainBean(containBean);
        snapshot.setField(field);
        snapshot.setOrigin(value);
        snapshots.add(snapshot);
        return encryptedValue;
    }
}
