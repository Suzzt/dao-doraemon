package org.dao.doraemon.database.crypto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.ibatis.builder.StaticSqlSource;
import org.apache.ibatis.executor.parameter.ParameterHandler;
import org.apache.ibatis.executor.resultset.ResultSetHandler;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Plugin;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.Configuration;
import org.dao.doraemon.database.crypto.annotated.Crypto;
import org.dao.doraemon.database.crypto.config.DefaultCryptoServiceConfig;
import org.dao.doraemon.database.crypto.interceptor.FieldDecryptInterceptor;
import org.dao.doraemon.database.crypto.interceptor.FieldEncryptInterceptor;
import org.dao.doraemon.database.crypto.server.impl.DefaultDecryptService;
import org.dao.doraemon.database.crypto.server.impl.DefaultEncryptService;
import org.dao.doraemon.database.crypto.util.ParameterCryptoUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 字段加解密回归测试.
 * <p>
 * 这里每一个用例都对应一个曾经真实存在的缺陷, 请不要因为"看起来太简单"而删掉.
 *
 * @author sucf
 * @since 1.0
 */
class CryptoRegressionTest {

    private static final String PLAIN = "13800001111";

    private static final String CIPHER = new DefaultEncryptService().encrypt(PLAIN);

    /* ------------------------------------------------------------------ 测试用模型 */

    static class Dept {

        @Crypto
        String leaderPhone;

        Dept(String leaderPhone) {
            this.leaderPhone = leaderPhone;
        }
    }

    static class User {

        Dept dept;

        User(Dept dept) {
            this.dept = dept;
        }
    }

    static class Req {

        List<User> users;
    }

    /**
     * 父子互持, 用于验证循环引用
     */
    static class Node {

        @Crypto
        String secret;
        Node peer;

        Node(String secret) {
            this.secret = secret;
        }
    }

    /**
     * java.util.Date 是实体里最常见的字段, 曾被当成普通 java bean 一路递归进 JDK 内部类
     */
    static class WithDate {

        @Crypto
        String phone = PLAIN;
        Date created = new Date();
    }

    /**
     * byte[] 曾被强转成 Object[] 导致 ClassCastException
     */
    static class WithPrimitiveArray {

        @Crypto
        String phone = PLAIN;
        byte[] avatar = {1, 2, 3};
    }

    /**
     * 重写 equals/hashCode, 模拟 Lombok @Data 生成的实体
     */
    static class LombokLike {

        @Crypto
        String phone;

        LombokLike(String phone) {
            this.phone = phone;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof LombokLike && Objects.equals(this.phone, ((LombokLike) o).phone);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(this.phone);
        }
    }

    static class TwoEqualBeans {

        LombokLike first;
        LombokLike second;
    }

    /* ------------------------------------------------------------------ 测试脚手架 */

    /**
     * 在 setParameters 被调用的那一刻回调, 用于观察"即将写入数据库"的值
     */
    private interface WriteProbe {

        void onWrite();
    }

    private static void encrypt(Object parameter) throws Throwable {
        CryptoRegressionTest.encrypt(parameter, null);
    }

    private static void encrypt(Object parameter, WriteProbe probe) throws Throwable {
        Method setParameters = ParameterHandler.class.getMethod("setParameters", PreparedStatement.class);
        ParameterHandler handler = new ParameterHandler() {
            @Override
            public Object getParameterObject() {
                return parameter;
            }

            @Override
            public void setParameters(PreparedStatement ps) {
                if (Objects.nonNull(probe)) {
                    probe.onWrite();
                }
            }
        };
        new FieldEncryptInterceptor().intercept(new Invocation(handler, setParameters, new Object[]{null}));
    }

    /**
     * 带 mappedStatement 字段的最小 ResultSetHandler, 让解密拦截器走完整的公开路径
     */
    static class FakeResultSetHandler implements ResultSetHandler {

        private final MappedStatement mappedStatement;
        private final Object result;

        FakeResultSetHandler(SqlCommandType commandType, Object result) {
            Configuration configuration = new Configuration();
            this.mappedStatement = new MappedStatement.Builder(configuration, "test.stmt",
                new StaticSqlSource(configuration, "select 1"), commandType).build();
            this.result = result;
        }

        @SuppressWarnings("unchecked")
        @Override
        public <E> List<E> handleResultSets(Statement stmt) {
            return (List<E>) this.result;
        }

        @Override
        public <E> org.apache.ibatis.cursor.Cursor<E> handleCursorResultSets(Statement stmt) {
            return null;
        }

        @Override
        public void handleOutputParameters(java.sql.CallableStatement cs) {
            // 测试不需要
        }
    }

    /**
     * 模拟"另一个 mybatis 插件也包装了 ResultSetHandler"的场景
     */
    @Intercepts({@Signature(type = ResultSetHandler.class, method = "handleResultSets", args = {Statement.class})})
    static class OtherPlugin implements Interceptor {

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            return invocation.proceed();
        }
    }

    private static Object decrypt(Object target) throws Throwable {
        Method handleResultSets = ResultSetHandler.class.getMethod("handleResultSets", Statement.class);
        return new FieldDecryptInterceptor()
            .intercept(new Invocation(target, handleResultSets, new Object[]{null}));
    }

    private static Map<String, Object> paramMap(Object value) {
        Map<String, Object> map = new HashMap<>();
        map.put("param1", value);
        return map;
    }

    @AfterEach
    void resetSettings() throws Exception {
        System.clearProperty(DefaultCryptoServiceConfig.DECRYPT_FAILURE_TOLERANT);
        Field cached = DefaultCryptoServiceConfig.class.getDeclaredField("decryptFailureTolerant");
        cached.setAccessible(true);
        cached.set(null, null);
    }

    /* ------------------------------------------------------------------ 用例 */

    @Test
    @DisplayName("共享引用: 只加密一次, 且业务对象还原为明文")
    void sharedReferenceShouldBeEncryptedOnlyOnce() throws Throwable {
        Dept shared = new Dept(PLAIN);
        Req req = new Req();
        // 同一个 Dept 实例被两条记录引用 —— 曾导致加密两次, 入库的是双重密文
        req.users = Arrays.asList(new User(shared), new User(shared));

        String[] valueAtWrite = new String[1];
        CryptoRegressionTest.encrypt(paramMap(req), () -> valueAtWrite[0] = shared.leaderPhone);

        assertEquals(CIPHER, valueAtWrite[0], "写入数据库的应当是单次加密的密文");
        assertEquals(PLAIN, new DefaultDecryptService().decrypt(valueAtWrite[0]), "单次解密应还原明文");
        assertEquals(PLAIN, shared.leaderPhone, "业务对象应被还原为明文, 不能残留密文");
    }

    @Test
    @DisplayName("循环引用: 不再无限递归")
    void cyclicReferenceShouldNotBlowUp() {
        Node first = new Node("secret-A");
        Node second = new Node("secret-B");
        first.peer = second;
        second.peer = first;

        assertDoesNotThrow(() -> CryptoRegressionTest.encrypt(paramMap(first)));
        assertEquals("secret-A", first.secret);
        assertEquals("secret-B", second.secret);
    }

    @Test
    @DisplayName("java.util.Date 字段: 不再递归进 JDK 内部类")
    void dateFieldShouldBeSkipped() throws Throwable {
        WithDate entity = new WithDate();
        Date created = entity.created;
        String[] valueAtWrite = new String[1];

        assertDoesNotThrow(
            () -> CryptoRegressionTest.encrypt(paramMap(entity), () -> valueAtWrite[0] = entity.phone));
        assertEquals(CIPHER, valueAtWrite[0], "Date 字段的存在不应影响同一实体上的加密");
        assertEquals(created.getTime(), entity.created.getTime(), "Date 字段不应被改动");
    }

    @Test
    @DisplayName("基本类型数组字段: 不再 ClassCastException")
    void primitiveArrayFieldShouldNotFail() throws Throwable {
        WithPrimitiveArray entity = new WithPrimitiveArray();
        String[] valueAtWrite = new String[1];

        assertDoesNotThrow(
            () -> CryptoRegressionTest.encrypt(paramMap(entity), () -> valueAtWrite[0] = entity.phone));
        assertEquals(CIPHER, valueAtWrite[0]);
        assertArrayEquals(new byte[]{1, 2, 3}, entity.avatar, "byte[] 内容不应被改动");
    }

    @Test
    @DisplayName("内容相同但实例不同(重写了 equals): 两者都要被加密")
    void equalContentDifferentInstancesShouldBothBeEncrypted() throws Throwable {
        TwoEqualBeans holder = new TwoEqualBeans();
        holder.first = new LombokLike(PLAIN);
        holder.second = new LombokLike(PLAIN);

        String[] valuesAtWrite = new String[2];
        CryptoRegressionTest.encrypt(paramMap(holder), () -> {
            valuesAtWrite[0] = holder.first.phone;
            valuesAtWrite[1] = holder.second.phone;
        });

        // 去重必须是 identity 语义, 用 equals 会把这两个实例判成同一个而漏加密
        assertEquals(CIPHER, valuesAtWrite[0]);
        assertEquals(CIPHER, valuesAtWrite[1]);
    }

    @Test
    @DisplayName("setParameters 抛异常时: 业务对象仍要被还原")
    void shouldRestorePlaintextWhenProceedFails() throws Exception {
        Dept dept = new Dept(PLAIN);
        Method setParameters = ParameterHandler.class.getMethod("setParameters", PreparedStatement.class);
        ParameterHandler handler = new ParameterHandler() {
            @Override
            public Object getParameterObject() {
                return paramMap(new User(dept));
            }

            @Override
            public void setParameters(PreparedStatement ps) {
                throw new IllegalStateException("模拟 TypeHandler 失败");
            }
        };

        // 注意: mybatis 的 Invocation.proceed() 不解包 InvocationTargetException
        // (真实运行时由 Plugin.invoke 统一解包), 所以这里断言到 Throwable 即可
        Throwable thrown = assertThrows(Throwable.class, () -> new FieldEncryptInterceptor()
            .intercept(new Invocation(handler, setParameters, new Object[]{null})));
        assertTrue(CryptoRegressionTest.rootCause(thrown) instanceof IllegalStateException,
            "原始异常应当照常抛出, 实际: " + CryptoRegressionTest.rootCause(thrown));
        assertEquals(PLAIN, dept.leaderPhone, "异常路径下也不能让业务对象残留密文");
    }

    @Test
    @DisplayName("共享引用解密: 不再重复解密")
    void sharedReferenceShouldBeDecryptedOnlyOnce() throws Throwable {
        Dept shared = new Dept(CIPHER);
        List<User> rows = Arrays.asList(new User(shared), new User(shared));

        assertDoesNotThrow(() -> decrypt(new FakeResultSetHandler(SqlCommandType.SELECT, rows)));
        assertEquals(PLAIN, shared.leaderPhone);
    }

    @Test
    @DisplayName("被其它 mybatis 插件包装后: 绝不能打断查询")
    void shouldNotBreakWhenWrappedByOtherPlugin() {
        Dept dept = new Dept(CIPHER);
        List<User> rows = new ArrayList<>(Arrays.asList(new User(dept)));
        Object wrapped = Plugin.wrap(new FakeResultSetHandler(SqlCommandType.SELECT, rows), new OtherPlugin());

        assertNotNull(wrapped);
        // 解不开代理链时最多跳过解密并告警, 不允许抛异常打断使用方的查询
        assertDoesNotThrow(() -> decrypt(wrapped));
    }

    @Test
    @DisplayName("被其它 mybatis 插件包装后: 解开代理链并正常解密")
    void shouldUnwrapOtherPluginProxy() throws Throwable {
        // 解包需要读 java.lang.reflect.Proxy 的私有字段, JDK9+ 的模块化限制下不可行.
        // 本工程运行在 JDK8, 该用例在 JDK8 上会真实执行.
        assumeTrue(CryptoRegressionTest.canAccessProxyHandler(),
            "当前 JDK 不允许反射访问 Proxy.h, 跳过(JDK8 下会执行)");

        Dept dept = new Dept(CIPHER);
        List<User> rows = new ArrayList<>(Arrays.asList(new User(dept)));
        Object wrapped = Plugin.wrap(new FakeResultSetHandler(SqlCommandType.SELECT, rows), new OtherPlugin());

        decrypt(wrapped);
        assertEquals(PLAIN, dept.leaderPhone, "插件链下解密不应失效");
    }

    private static boolean canAccessProxyHandler() {
        try {
            Field handlerField = java.lang.reflect.Proxy.class.getDeclaredField("h");
            handlerField.setAccessible(true);
            return true;
        } catch (RuntimeException | ReflectiveOperationException e) {
            return false;
        }
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (Objects.nonNull(current.getCause())) {
            current = current.getCause();
        }
        return current;
    }

    @Test
    @DisplayName("非 SELECT 语句: 不做解密")
    void shouldNotDecryptForNonSelect() throws Throwable {
        Dept dept = new Dept(CIPHER);
        List<User> rows = Arrays.asList(new User(dept));

        decrypt(new FakeResultSetHandler(SqlCommandType.INSERT, rows));
        assertEquals(CIPHER, dept.leaderPhone, "非查询语句不应被解密");
    }

    @Test
    @DisplayName("存量明文数据 + 严格模式: 报错信息要能指导修复")
    void legacyPlaintextShouldFailFastWithHint() {
        Dept dept = new Dept(PLAIN);
        List<User> rows = Arrays.asList(new User(dept));

        Throwable thrown = assertThrows(Throwable.class,
            () -> decrypt(new FakeResultSetHandler(SqlCommandType.SELECT, rows)));
        Throwable root = thrown;
        while (Objects.nonNull(root.getMessage())
            && !root.getMessage().contains(DefaultCryptoServiceConfig.DECRYPT_FAILURE_TOLERANT)
            && Objects.nonNull(root.getCause())) {
            root = root.getCause();
        }
        assertTrue(String.valueOf(root.getMessage()).contains(DefaultCryptoServiceConfig.DECRYPT_FAILURE_TOLERANT),
            "异常信息应提示容错开关, 实际: " + root.getMessage());
    }

    @Test
    @DisplayName("存量明文数据 + 容错模式: 原值返回, 不打断查询")
    void legacyPlaintextShouldBeTolerated() throws Throwable {
        System.setProperty(DefaultCryptoServiceConfig.DECRYPT_FAILURE_TOLERANT, "true");
        Field cached = DefaultCryptoServiceConfig.class.getDeclaredField("decryptFailureTolerant");
        cached.setAccessible(true);
        cached.set(null, null);

        Dept dept = new Dept(PLAIN);
        List<User> rows = Arrays.asList(new User(dept));

        assertDoesNotThrow(() -> decrypt(new FakeResultSetHandler(SqlCommandType.SELECT, rows)));
        assertEquals(PLAIN, dept.leaderPhone, "容错模式下应原样返回");
    }

    @Test
    @DisplayName("方法参数加密: 只处理标注了 @Crypto 的 String 参数")
    void shouldEncryptAnnotatedStringParameterOnly() throws Exception {
        Method method = ParamHolder.class.getMethod("query", String.class, String.class, Integer.class);
        Object[] args = {PLAIN, PLAIN, 1};

        ParameterCryptoUtil.encryptArgs(method, args);

        assertEquals(CIPHER, args[0], "标注了 @Crypto 的参数应被加密");
        assertEquals(PLAIN, args[1], "未标注的参数不应被改动");
        assertEquals(1, args[2]);
        assertTrue(ParameterCryptoUtil.hasCryptoParameter(ParamHolder.class));
    }

    public interface ParamHolder {

        void query(@Crypto String phone, String name, Integer age);
    }
}
