package com.hmdp.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.CACHE_SHOP_TYPE_KEY;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    private final StringRedisTemplate stringRedisTemplate;

    public ShopTypeServiceImpl(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }
    /**
     * 返回所有店铺类型
     *
     * @return 店铺类型列表
     */
    @Override
    public List<ShopType> queryTypeList() {

        //从Redis查询店铺类型列表
        List<String> shopTypeJsonList = stringRedisTemplate.opsForList().range(CACHE_SHOP_TYPE_KEY, 0, -1);

        //判断是否存在
        if(shopTypeJsonList != null && !shopTypeJsonList.isEmpty()){
            //要是存在，将JSON字符串列表  转成 ShopType列表
            return shopTypeJsonList.stream()
                    .map(json -> JSONUtil.toBean(json, ShopType.class))
                    .collect(Collectors.toList());
        }

        //要是不存在，从数据库查询店铺类型列表
        List<ShopType> typeList = query().orderByAsc("sort").list();

        //判断是否存在
        if(CollUtil.isEmpty(typeList)){
            return Collections.emptyList();
        }

        //将数据加入到Redis中去
        //需要先将shopType类型的List对象转成JSONString类型的List对象
        List<String> jsonList = typeList.stream()
                .map(JSONUtil::toJsonStr)
                .collect(Collectors.toList());

        //然后将数据存入Redis中
        stringRedisTemplate.opsForList().rightPushAll(CACHE_SHOP_TYPE_KEY, jsonList);

        //返回
        return typeList;
    }
}
