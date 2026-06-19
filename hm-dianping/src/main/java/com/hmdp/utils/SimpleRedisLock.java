package com.hmdp.utils;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.TimeUnit;


public class SimpleRedisLock implements ILock {


    private String name;//这里是用户的名称
    private StringRedisTemplate stringRedisTemplate;

    public SimpleRedisLock(String name, StringRedisTemplate stringRedisTemplate) {
        this.name = name;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    private static final String KEY_PREFIX = "lock:";
    private static final String ID_PREFIX = UUID.randomUUID().toString()+"-";

    //这个地方是
    private static final DefaultRedisScript<Long>UNLOCK_SCRIPT;//这个是Spring提供的执行Redis Lua脚本的封装类
    static {//静态代码块加载Lua脚本
        UNLOCK_SCRIPT = new DefaultRedisScript<>();
        // 读取resources下的unlock.lua文件
        UNLOCK_SCRIPT.setLocation(new ClassPathResource("unlock.lua"));
        // 指定脚本执行后返回Long类型结果
        UNLOCK_SCRIPT.setResultType(Long.class);
    }

    @Override
    public boolean tryLock(long timeoutSec) {
        //获取线程标识
        String threadId = ID_PREFIX + Thread.currentThread().getId();
        //获取锁
        Boolean success = stringRedisTemplate.opsForValue().setIfAbsent(KEY_PREFIX + name, threadId, timeoutSec, TimeUnit.SECONDS);
        return Boolean.TRUE.equals(success);
    }

    //下面是使用lua脚本来执行释放锁的操作，主要是为了保证  判断锁和释放锁的原子性
    @Override
    public void unlock() {
        //调用Lua脚本
        stringRedisTemplate.execute(
                UNLOCK_SCRIPT,
                // KEYS数组：脚本里的 KEYS[1]，存入Redis的锁的key
                Collections.singletonList(KEY_PREFIX + name),
                // ARGV参数：脚本里的 ARGV[1]，真实线程值
                ID_PREFIX + Thread.currentThread().getId()
        );
    }


//    @Override
//    public void unlock() {
//        //需要判断是不是自己的锁
//        //先获取当前线程表示
//        String threadId = ID_PREFIX + Thread.currentThread().getId();
//        //获取存在Redis中的表示
//        String id = stringRedisTemplate.opsForValue().get(KET_PREFIX + name);
//        if(threadId.equals(id)){
//            stringRedisTemplate.delete(KET_PREFIX + name);
//        }
//    }
}
