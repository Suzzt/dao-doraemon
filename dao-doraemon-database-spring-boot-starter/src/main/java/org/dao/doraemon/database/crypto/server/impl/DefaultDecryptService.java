package org.dao.doraemon.database.crypto.server.impl;

import java.security.GeneralSecurityException;
import org.dao.doraemon.database.crypto.config.DefaultCryptoServiceConfig;
import org.dao.doraemon.database.crypto.server.DecryptService;
import org.dao.doraemon.database.crypto.util.AESUtil;

/**
 * 默认解密实现: AES-128/ECB. 密钥来源见 {@link DefaultEncryptService}.
 *
 * @author wuzhenhong
 * @since 1.0
 */
public class DefaultDecryptService implements DecryptService {

    @Override
    public String decrypt(String cryptVal) {
        try {
            return AESUtil.decryptECB(DefaultCryptoServiceConfig.getAesKey(), cryptVal);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("解密失败", e);
        }
    }
}
