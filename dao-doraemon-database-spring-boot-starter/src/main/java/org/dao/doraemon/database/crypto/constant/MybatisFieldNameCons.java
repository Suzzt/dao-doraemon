package org.dao.doraemon.database.crypto.constant;

/**
 * mybatis 内部字段名常量
 *
 * @author wuzhenhong
 * @since 1.0
 */
public final class MybatisFieldNameCons {

    public static final String MAPPED_STATEMENT = "mappedStatement";
    public static final String BOUND_SQL = "boundSql";
    /**
     * JDK 动态代理持有 InvocationHandler 的字段名, 用于解开 mybatis 的 Plugin 代理链
     */
    public static final String PLUGIN_HANDLER = "h";
    /**
     * {@link org.apache.ibatis.plugin.Plugin} 持有被代理对象的字段名
     */
    public static final String PLUGIN_TARGET = "target";

    private MybatisFieldNameCons() {
        throw new UnsupportedOperationException("do not instance!");
    }
}
