# dao-doraemon-database-spring-boot-starter

MyBatis 字段级透明加解密。敏感字段在数据库里是密文，业务代码不用感知加解密。

## 工作方式

三条数据通路：

| 通路 | 实现 | 说明 |
|---|---|---|
| 写入 | `FieldEncryptInterceptor` 拦 `ParameterHandler.setParameters` | 把参数对象里标了 `@Crypto` 的 String 字段临时改写成密文，让 MyBatis 写入 PreparedStatement，随后立刻还原成明文，业务对象不受影响 |
| 读取 | `FieldDecryptInterceptor` 拦 `ResultSetHandler.handleResultSets` | 只处理 SELECT，把结果对象里标了 `@Crypto` 的字段解密 |
| 查询条件 | `ConfigMapperBeanPostProcessor` 给 Mapper 套代理 | 把标了 `@Crypto` 的 String 入参加密后再传给 MyBatis（库里存的是密文，等值查询必须拿密文去比） |

## 快速开始

字段加密——标在实体的 String 字段上：

```java
public class User {
    @Crypto
    private String phone;
}
```

查询条件加密——标在 Mapper 方法参数上：

```java
public interface UserMapper {
    User selectByPhone(@Crypto @Param("phone") String phone);
}
```

自定义加解密策略：

```java
@Component
public class MyEncryptService implements EncryptService {
    @Autowired private KmsClient kmsClient;      // 可以注入依赖
    @Override public String encrypt(String originVal) { ... }
}
```

```java
@Crypto(encryptClass = MyEncryptService.class, decryptClass = MyDecryptService.class)
private String idCard;
```

## 配置

优先级：JVM 系统属性 > 环境变量 > classpath 下的 `default_crypt.properties`。

| 配置项 | 环境变量 | 默认值 | 说明 |
|---|---|---|---|
| `dao.doraemon.crypto.aes.key` | `DAO_DORAEMON_CRYPTO_AES_KEY` | 内置演示密钥 | 默认策略使用的 AES-128 密钥，必须 16 字节 |
| `dao.doraemon.crypto.decrypt-failure-tolerant` | `DAO_DORAEMON_CRYPTO_DECRYPT_FAILURE_TOLERANT` | `false` | 解密失败时是否只记 warn 并返回原值 |
| `dao.doraemon.crypto.enabled` | — | `true` | 设为 `false` 整体关闭本组件 |

`default_crypt.properties` 还支持指定默认策略类：

```properties
defaultEncryptService=com.your.company.MyEncryptService
defaultDecryptService=com.your.company.MyDecryptService
dao.doraemon.crypto.aes.key=your-16-byte-key
```

---

## ⚠️ 使用约束

下面这些是组件当前的设计边界，踩到了不会报错、只会静默不生效或产生意外结果，请务必先读一遍。

### 1. 生产环境必须配置密钥

不配置时会回退到**内置演示密钥**，该密钥以明文公开在本组件源码中，用它加密等于没有加密。未配置时启动会打出 WARN，请不要忽略。

### 2. 默认策略用的是 ECB，这是刻意的，但有代价

通路三（查询条件加密）要求「同一明文每次加密得到同一密文」，否则等值查询无法进行，所以默认实现采用了确定性加密（AES-ECB）。代价是**相同明文产生相同密文，会泄露数据分布**——比如能看出哪些用户手机号相同、某个值出现了多少次。

要同时兼顾安全性与等值查询，业界做法是：

- 数据本身用带随机 IV 的 CBC/GCM 加密（`AESUtil` 提供了 `encryptCBC`/`decryptCBC`）；
- 另建一列 HMAC 盲索引（blind index）专门用于等值查询。

本组件不提供盲索引能力，如果你的场景对分布泄露敏感，需要自行实现 `EncryptService` 并配合额外的索引列。

### 3. `@Crypto` 只对 String 生效

以下位置标了注解**不会生效**，但会在启动或首次访问时打出 WARN：

- 非 String 类型的字段，包括 `List<String>`、`String[]`、自定义 bean；
- `static` 或 `final` 字段（加解密需要回写字段值）；
- Mapper 方法或切面方法的非 String 参数。

需要加密集合里的每个元素时，请改为在元素对象的 String 字段上标注。

### 4. 解密后的明文会进入 MyBatis 二级缓存

解密发生在 `handleResultSets` 内部，而 `CachingExecutor` 是在查询返回**之后**才把结果放进二级缓存，因此进缓存的是**已解密的明文对象**。

如果你的二级缓存是 Redis、Ehcache 磁盘等**会把对象序列化到外部介质**的实现，明文就会落到缓存介质上，「数据库里存密文」的防护会被绕过。这种情况下请对相关 Mapper 关闭二级缓存，或改用不落盘的本地缓存。

一级缓存（SqlSession 本地缓存）只在内存中，不受此影响。

### 5. `@CryptoNecessary` 切面与 Mapper 参数代理不要叠加

两者都会加密标了 `@Crypto` 的 String 参数。如果同一个值先被切面加密、又传给同样标了 `@Crypto` 的 Mapper 方法参数，**会被加密两次**，等值查询查不到任何数据。

二者只应择一使用：

- Mapper 参数上标 `@Crypto`（推荐，离数据库最近，语义最清晰）；
- 或在标了 `@CryptoNecessary` 的类中，对方法参数标 `@Crypto`，此时 Mapper 参数上**不要**再标。

### 6. 多层策略的 `decryptClass` 必须写成逆序

`encryptClass` 和 `decryptClass` 都按声明顺序依次执行。`encryptClass = {A, B}` 产生的是 `B(A(明文))`，因此解密必须先解 B 再解 A：

```java
@Crypto(encryptClass = {A.class, B.class},
        decryptClass = {BReverse.class, AReverse.class})   // 注意是逆序
```

写成同序无法还原明文。配置多层时会打出 WARN 提醒。

### 7. `resultType="map"` 的查询不会被解密

注解挂在实体字段上，返回 `List<Map<String, Object>>` 时没有字段可供读取注解，因此不做解密。需要解密请使用实体类作为 `resultType`。

### 8. 给存量表启用加密时，先打开容错开关

给一张已有数据的表新增字段加密，必然经历「新数据是密文、老数据是明文」的共存期。默认严格模式下，一旦查到老数据会抛异常打断整条查询。

灰度期请先打开容错：

```properties
dao.doraemon.crypto.decrypt-failure-tolerant=true
```

此时解密失败只记 warn 并返回原值。存量数据全部刷成密文后，再关掉容错恢复快速失败。

### 9. 依赖为 provided，需要使用方自行引入

本组件的 mybatis、mybatis-spring、spring-boot-starter-aop、spring-boot-starter-jdbc 均为 `provided` 作用域，不会传递。缺少 mybatis 时自动配置整体不生效；缺少 aspectj 时 `@CryptoNecessary` 切面不会注册（`@Crypto` 字段加解密仍正常工作）。

## 回归测试

`src/test/java/org/dao/doraemon/database/crypto/CryptoRegressionTest.java` 覆盖了共享引用重复加解密、循环引用、`java.util.Date` / `byte[]` 字段、异常路径下的明文还原、插件代理链解包、存量明文容错等场景。**每个用例都对应一个真实存在过的缺陷，请不要因为看起来简单而删除。**

父 pom 全局配置了 `skipTests=true`，本模块已单独覆盖为 `false`。
