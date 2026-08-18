package org.dao.doraemon.database.crypto.aspect;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.dao.doraemon.database.crypto.annotated.Crypto;
import org.dao.doraemon.database.crypto.annotated.CryptoNecessary;
import org.dao.doraemon.database.crypto.util.ParameterCryptoUtil;

/**
 * 对标了 {@link CryptoNecessary} 的类, 把方法上标了 {@link Crypto} 的 String 参数加密后再进入方法体.
 * <p>
 * 注意: 若同一个值在本切面加密后又传给同样标了 {@link Crypto} 的 mapper 方法参数, 会被加密两次,
 * 导致等值查询查不到数据. 两处只应择一使用.
 *
 * @author wuzhenhong
 * @since 1.0
 */
@Aspect
public class CryptoAspect {

    @Around("@within(org.dao.doraemon.database.crypto.annotated.CryptoNecessary)")
    public Object beforePointcut(ProceedingJoinPoint joinPoint) throws Throwable {
        Object[] args = joinPoint.getArgs();
        Signature signature = joinPoint.getSignature();
        if (signature instanceof MethodSignature) {
            ParameterCryptoUtil.encryptArgs(((MethodSignature) signature).getMethod(), args);
        }
        return joinPoint.proceed(args);
    }
}
