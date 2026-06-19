package com.hmdp.service.impl;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisData;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private CacheClient cacheClient;


    /**
     * 根据ID查询店铺信息
     * @param id
     * @return
     */
    @Override
    public Result queryById(Long id) {

        //缓存穿透
        Shop shop = cacheClient.queryWithPassThrough(CACHE_SHOP_KEY, id, Shop.class, this::getById, CACHE_SHOP_TTL, TimeUnit.MINUTES);

        //互斥锁解决缓存击穿
//        Shop shop = queryWithMutex(id);

        //逻辑过期解决缓存击穿
//        Shop shop = cacheClient.queryWithLogicalExpire(CACHE_SHOP_KEY, id, Shop.class, this::getById, CACHE_SHOP_TTL,TimeUnit.MINUTES);


        if(shop == null){
            return Result.fail("店铺不存在！");
        }
        return Result.ok(shop);
    }

//    //缓存穿透的代码封装起来
//    public Shop queryWithPassThrough(Long id){
//        String key = CACHE_SHOP_KEY + id;
//        //1、从Redis中查询商铺缓存
//        String shopJson = stringRedisTemplate.opsForValue().get(key);
//
//        //2、判断是否存在
//        if(StrUtil.isNotBlank(shopJson)){//这个地方只有字符串是存在有效字符才会返回true
//            //3、存在，直接返回
//            return JSONUtil.toBean(shopJson, Shop.class);
//        }
//        //这个地方前面要是有真实数值也就return了已经
//        if (shopJson != null) {
//            //缓存穿透：数据库中不存在，缓存空对象
//            return null;
//        }
//
//        Shop shop = getById(id);
//
//        //5、数据库中不存在，返回错误
//        if(Objects.isNull(shop)){
//            //缓存穿透：数据库中不存在，缓存空对象
//            stringRedisTemplate.opsForValue().set(key, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
//            return null;
//        }
//
//        //6、存在，写入Redis，并且设置过期时间
//        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(shop), CACHE_SHOP_TTL, TimeUnit.MINUTES);
//        return shop;
//    }


    //互斥锁解决缓存击穿
    public Shop queryWithMutex(Long id){
        String key = CACHE_SHOP_KEY + id;
        //1、从Redis中查询商铺缓存
        String shopJson = stringRedisTemplate.opsForValue().get(key);

        //2、判断是否存在
        if(StrUtil.isNotBlank(shopJson)){//这个地方只有字符串是存在有效字符才会返回true
            //3、存在，直接返回
            return JSONUtil.toBean(shopJson, Shop.class);
        }
        //这个地方前面要是有真实数值也就return了已经
        if (shopJson != null) {
            //缓存穿透：数据库中不存在，缓存空对象
            return null;
        }

        //获取互斥锁
        String lockKey = LOCK_SHOP_KEY + id;
        Shop shop = null;
        try {
            boolean isLock = tryLock(lockKey);

            //判断是否获取成功
            if(!isLock){
                //失败则休眠
                Thread.sleep(50);
                return queryWithMutex(id);//使用递归重新获取
            }

            //获取锁成功应该再次检测Redis缓存是否存在，做doubleCheck
            shopJson = stringRedisTemplate.opsForValue().get(key);
            if(StrUtil.isNotBlank(shopJson)){//这个地方只有字符串是存在有效字符才会返回true
                //3、存在，直接返回
                return JSONUtil.toBean(shopJson, Shop.class);
            }

            //未命中，根据ID查数据库
            shop = getById(id);

            //5、数据库中不存在，返回错误
            if(Objects.isNull(shop)){
                //缓存穿透：数据库中不存在，缓存空对象
                stringRedisTemplate.opsForValue().set(key, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
                return null;
            }

            //6、存在，写入Redis，并且设置过期时间
            stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(shop), CACHE_SHOP_TTL, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }finally {
            //释放锁
            unlock(lockKey);
        }
        return shop;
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

    //逻辑过期解决缓存击穿
    public Shop queryWithLogicalExpire(Long id){
        String key = CACHE_SHOP_KEY + id;
        //1、从Redis中查询商铺缓存
        String shopJson = stringRedisTemplate.opsForValue().get(key);

        //2、判断是否存在
        if(StrUtil.isBlank(shopJson)){//这个地方只有字符串是存在有效字符才会返回true
            //3、未命中，返回空，说明当前商品不存在逻辑过期
            return null;
        }

        //命中，将缓存反序列化为对象
        RedisData redisData = JSONUtil.toBean(shopJson, RedisData.class);
        Shop shop = JSONUtil.toBean((JSONObject) redisData.getData(), Shop.class);
        LocalDateTime expireTime = redisData.getExpireTime();
        if(expireTime.isAfter(LocalDateTime.now())){
            //未过期  直接返回
            return shop;
        }
        //已过期，缓存重建
        //尝试获取锁
        String lockKey = LOCK_SHOP_KEY + id;
        boolean isLock = tryLock(lockKey);
        if(isLock){
            // 获取成功，应该再次查缓存，看缓存是否过期，若缓存过期则开启独立线程，使用线程池来做。
            CACHE_REBUILD_EXECUTOR.submit(() -> {
                try {
                    //重建缓存
                    this.saveShop2Redis(id,20L);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }finally {
                    //释放锁
                    unlock(lockKey);
                }
            });
        }
        //获取失败，返回缓存中旧信息
        return shop;
    }

    //新建一个线程池
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);

    //将店铺信息，设置逻辑过期时间，存放到RedisData中
    public void saveShop2Redis(Long id, Long expireSeconds) throws InterruptedException {
        //查询店铺数据
        Shop shop = getById(id);
        Thread.sleep(200);
        //封装成逻辑过期
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expireSeconds));
        //写入Redis，没有设置TTL，说明是永久有效的
        stringRedisTemplate.opsForValue().set(CACHE_SHOP_KEY + id, JSONUtil.toJsonStr(redisData));
    }



    @Override
    public Result update(Shop shop) {
        Long id = shop.getId();
        if(id == null){
            return Result.fail("店铺id不能为空!");
        }
        //更新数据库
        updateById(shop);

        //删除缓存
        stringRedisTemplate.delete(CACHE_SHOP_KEY + id);
        return Result.ok();
    }
}
