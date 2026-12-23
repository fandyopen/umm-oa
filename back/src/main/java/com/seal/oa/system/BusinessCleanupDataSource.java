package com.seal.oa.system;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;
import javax.sql.DataSource;
import java.lang.reflect.*;
import java.sql.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** One visibility rule for business lists, aggregates, exports and guarded writes. */
@Component
public class BusinessCleanupDataSource implements BeanPostProcessor {
    public interface Visibility { void enableCleanupVisibility(); }
    @Override public Object postProcessAfterInitialization(Object bean,String name){
        if(!(bean instanceof DataSource source)||bean instanceof Visibility)return bean;
        var enabled=new AtomicBoolean(false);
        return Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{DataSource.class,Visibility.class,AutoCloseable.class},(proxy,method,args)->{
            if(method.getDeclaringClass()==Visibility.class){enabled.set(true);return null;}
            Object value=invoke(source,method,args);
            return method.getName().equals("getConnection")?connection((Connection)value,enabled):value;
        });
    }
    private static Object invoke(Object target,Method method,Object[] args)throws Throwable {try{return method.invoke(target,args);}catch(InvocationTargetException e){throw e.getCause();}}
    private static boolean active(AtomicBoolean enabled){return enabled.get()&&!BusinessCleanupScope.raw();}
    private static Connection connection(Connection connection,AtomicBoolean enabled){
        return (Connection)Proxy.newProxyInstance(BusinessCleanupDataSource.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
            if(active(enabled)&&method.getName().startsWith("prepare")&&args!=null&&args.length>0&&args[0] instanceof String sql){args=args.clone();args[0]=BusinessCleanupSql.rewrite(BusinessRecordArchiveSql.rewrite(sql));}
            Object value=invoke(connection,method,args);
            if(method.getName().equals("createStatement"))return Proxy.newProxyInstance(BusinessCleanupDataSource.class.getClassLoader(),new Class<?>[]{Statement.class},(p,m,a)->{
                if(active(enabled)&&SetHolder.EXECUTE.contains(m.getName())&&a!=null&&a.length>0&&a[0] instanceof String sql){a=a.clone();a[0]=BusinessCleanupSql.rewrite(BusinessRecordArchiveSql.rewrite(sql));}return invoke(value,m,a);
            });
            return value;
        });
    }
    private static final class SetHolder {static final java.util.Set<String> EXECUTE=java.util.Set.of("execute","executeQuery","executeUpdate","executeLargeUpdate","addBatch");}
}
