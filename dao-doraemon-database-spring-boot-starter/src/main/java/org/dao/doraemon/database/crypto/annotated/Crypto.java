package org.dao.doraemon.database.crypto.annotated;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.dao.doraemon.database.crypto.server.DecryptService;
import org.dao.doraemon.database.crypto.server.EncryptService;

/**
 * 标记某字段是否需要加密字段
 *
 * @author wuzhenhong
 * @since 1.0
 */
@Target({ElementType.FIELD, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Crypto {

    /**
     * 被标注的字段是否需要加密
     */
    boolean encrypt() default true;

    /**
     * 被标注的字段是否需要解密
     */
    boolean decrypt() default true;

    /**
     * 加密策略, 不指定则使用默认策略.
     * <p>
     * 配置多个时按声明顺序【依次叠加】加密: {@code {A, B}} 得到的是 {@code B(A(明文))}.
     */
    Class<? extends EncryptService>[] encryptClass() default {};

    /**
     * 解密策略, 不指定则使用默认策略.
     * <p>
     * <b>注意: 同样按声明顺序依次执行, 因此配置多层时必须写成 {@link #encryptClass()} 的逆序。</b>
     * 例如 {@code encryptClass = {A, B}} 对应 {@code decryptClass = {B的逆, A的逆}},
     * 写成同序会导致无法还原明文.
     */
    Class<? extends DecryptService>[] decryptClass() default {};
}
