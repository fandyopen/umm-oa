package com.seal.oa.system;

import java.util.function.Supplier;

/** Maintenance reads must see retained rows; ordinary business reads exclude them. */
public final class BusinessCleanupScope {
    private static final ThreadLocal<Integer> RAW=ThreadLocal.withInitial(()->0);
    private BusinessCleanupScope() {}
    public static boolean raw(){return RAW.get()>0;}
    public static <T> T raw(Supplier<T> work){int before=RAW.get();RAW.set(before+1);try{return work.get();}finally{if(before==0)RAW.remove();else RAW.set(before);}}
    public static <T> T business(Supplier<T> work){int before=RAW.get();RAW.remove();try{return work.get();}finally{if(before>0)RAW.set(before);}}
    public static void enter(){RAW.set(RAW.get()+1);}
    public static void exit(){int n=RAW.get()-1;if(n<=0)RAW.remove();else RAW.set(n);}
}
