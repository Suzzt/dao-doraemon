package org.dao.doraemon.database.crypto.server.impl;

import java.security.GeneralSecurityException;
import org.dao.doraemon.database.crypto.config.DefaultCryptoServiceConfig;
import org.dao.doraemon.database.crypto.server.EncryptService;
import org.dao.doraemon.database.crypto.util.AESUtil;

/**
 * 默认加密实现: AES-128/ECB.
 * <p>
 * 密钥通过 {@link DefaultCryptoServiceConfig#AES_KEY} 配置; 未配置时会退回内置演示密钥
 * 并打出启动告警. <b>生产环境必须配置真实密钥, 或自行实现 {@link EncryptService}。</b>
 *
 * @author wuzhenhong
 * @since 1.0
 */
public class DefaultEncryptService implements EncryptService {

    @Override
    public String encrypt(String originVal) {
        try {
            return AESUtil.encryptECB(DefaultCryptoServiceConfig.getAesKey(), originVal);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("加密失败", e);
        }
    }
}
