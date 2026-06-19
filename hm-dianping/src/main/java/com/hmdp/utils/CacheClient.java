package com.hmdp.utils;


import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static com.hmdp.utils.RedisConstants.*;

@Slf4j
@Component
public class CacheClient {

    private final StringRedisTemplate stringRedisTemplate;

    public CacheClient(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    //将任意JAVA对象序列化为JSON并存储在String类型的Key中并且可以设置TTL过期时间
    public void set(String key, Object value, Long time, TimeUnit timeUnit) {
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value), time, timeUnit);//一个是过期数值，一个是时间单位
    }

    //将任意JAVA对象序列化为JSON并存储在String类型的Key中并且可以设置逻辑过期时间，用于处理缓存击穿问题
    public void setWithLogicalExpire(String key, Object value, Long time, TimeUnit timeUnit) {
        //将value变成
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(timeUnit.toSeconds(time)));

        //写入Redis
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }

    //缓存穿透
    public <T, ID> T queryWithPassThrough(
            String keyPrefix, ID id, Class<T> type, Function<ID, T> dbFallback, Long time, TimeUnit timeUnit){
        String key = keyPrefix + id;
        //1、从Redis中查询缓存
        String json = stringRedisTemplate.opsForValue().get(key);

        //2、判断是否存在
        if(StrUtil.isNotBlank(json)){//这个地方只有字符串是存在有效字符才会返回true
            //3、存在，直接返回
            return JSONUtil.toBean(json, type);
        }
        //这个地方前面要是有真实数值也就return了已经
        if (json != null) {
            //缓存穿透：数据库中不存在，缓存空对象
            return null;
        }

        T t = dbFallback.apply(id);

        //5、数据库中不存在，返回错误
        if(Objects.isNull(t)){
            //缓存穿透：数据库中不存在，缓存空对象
            stringRedisTemplate.opsForValue().set(key, "", time, timeUnit);
            return null;
        }

        //6、存在，写入Redis，并且设置过期时间
        this.set(key, t, time, timeUnit);
        return t;
    }

    //新建一个线程池
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);

    //逻辑过期解决缓存击穿
    public <T, ID> T queryWithLogicalExpire(
            String keyPrefix, ID id, Class<T> type, Function<ID, T> dbFallback, Long time, TimeUnit timeUnit){
        String key = keyPrefix + id;
        //1、从Redis中查询商铺缓存
        String jsonStr = stringRedisTemplate.opsForValue().get(key);

        //2、判断是否存在
        if(StrUtil.isBlank(jsonStr)){//这个地方只有字符串是存在有效字符才会返回true
            //3、未命中，返回空，说明当前商品不存在逻辑过期，直接返回失败信息
            return null;
        }

        //命中，将缓存反序列化为对象
        RedisData redisData = JSONUtil.toBean(jsonStr, RedisData.class);
        JSONObject data = (JSONObject) redisData.getData();
        T t = JSONUtil.toBean(data, type);
        LocalDateTime expireTime = redisData.getExpireTime();
        if(expireTime.isAfter(LocalDateTime.now())){
            //未过期  直接返回
            return t;
        }
        //已过期，缓存重建
        //尝试获取锁
        String lockKey = LOCK_SHOP_KEY + id;
        boolean isLock = tryLock(lockKey);
        if(isLock){
            // 获取成功，应该再次查缓存，看缓存是否过期，若缓存过期则开启独立线程，使用线程池来做。
            jsonStr = stringRedisTemplate.opsForValue().get(key);
            if(StrUtil.isBlank(jsonStr)){
                unlock(lockKey);
                return null;
            }
            RedisData redisData1= JSONUtil.toBean(jsonStr, RedisData.class);
            JSONObject data1 = (JSONObject)redisData1.getData();
            t = JSONUtil.toBean(data1, type);
            expireTime = redisData1.getExpireTime();
            if(expireTime.isAfter(LocalDateTime.now())){
                unlock(lockKey);//这个地方二次校验，发现未过期时，需要释放锁
                return t;
            }

            //说明获取失败，下面查询数据库
            CACHE_REBUILD_EXECUTOR.submit(() -> {
                try {
                    //查询数据库
                    T t1 = dbFallback.apply(id);
                    //将查询到的数据保存到Redis
                        this.setWithLogicalExpire(key, t1, time, timeUnit);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }finally {
                    //释放锁
                    unlock(lockKey);
                }
            });
        }

        //获取失败，返回缓存中旧信息
        return t;
    }


    //获取锁，设置锁
    private boolean tryLock(String key){
        //就是在Redis中设置一个key，值随便设置一个，过期时间设置为10秒，只有当这个key不存在的时候才会设置成功
        boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", LOCK_SHOP_TTL, TimeUnit.SECONDS);
        //这个地方使用Boolean对象的原因是后面可能会由于网络的原因出现 null空指针  使用boolean编译上可能会报错
        return BooleanUtil.isTrue(flag);//要是最终是null的话 返回false  说明Redis异常  获取失败
    }

    //释放锁
    private void unlock(String key){
        stringRedisTemplate.delete(key);
    }
}
