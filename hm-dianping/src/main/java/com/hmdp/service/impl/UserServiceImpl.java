package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.util.RandomUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.SystemConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.servlet.http.HttpSession;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 发送手机验证码
     * @param phone
     * @param session
     * @return
     */
    @Override
    public Result sendCode(String phone, HttpSession session) {
        //1、校验手机号
        if(RegexUtils.isPhoneInvalid(phone)){//手机号不符合
            return Result.fail("手机号格式错误");
        }

        //2、生成验证码
        String code = RandomUtil.randomNumbers(6);//生成六位随机数字

        //3、保存验证码到session
//        session.setAttribute("code", code);
        //3、保存验证码到Redis，设置过期时间为2分钟
        stringRedisTemplate.opsForValue().set(LOGIN_CODE_KEY + phone, code, 2, TimeUnit.MINUTES);

        //4、发送验证码(这里是模拟后台向手机发送验证码)
        log.debug("发送短信验证码成功，验证码：{}", code);

        return Result.ok();
    }

    /**
     * 验证码登录、注册
     * @param loginForm
     * @param session
     * @return
     */
    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        //1、校验手机号
        String phone = loginForm.getPhone();
        if(RegexUtils.isPhoneInvalid(phone)){
            return Result.fail("手机号格式错误");
        }

        //2、校验验证码
        String code = loginForm.getCode();
        if(RegexUtils.isCodeInvalid(code)){
            return Result.fail("验证码格式错误");
        }

//        //3、从session获取验证码并校验
//        String cacheCode = session.getAttribute("code").toString();
//        if(cacheCode == null || !code.equals(cacheCode)){
//            return Result.fail("验证码错误");
//        }

        //3、从Redis中获取验证码并验证
        String cacheCode = stringRedisTemplate.opsForValue().get(LOGIN_CODE_KEY + phone);
        if(cacheCode==null||!cacheCode.equals(code)){
            return Result.fail("验证码错误");
        }

        //4、根据手机号查询用户
        //这个地方不懂是什么意思
        //select * from tb_user where phone = ?
        User user = query().eq("phone", phone).one();

        //5、判断用户是否存在
        if(user == null){
            //6、如果不存在，创建新用户并保存，
            //这个地方不明白其他字段怎么办？不用存进去吗 -----------这个意思是，
            //  其他字段不需要存进去，只有手机号是必须的，其他字段可以在后续完善用户信息的时候再补充
            user = createUserWithPhone(phone);
        }
//        //7、将用户保存到session
//        session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));//自动将User中所有属性拷贝到DTO当中去

        //7、生成随机token
        String token = UUID.randomUUID().toString();
        //将User对象转为HashMap存储
        UserDTO userDTO = BeanUtil.toBean(user, UserDTO.class);
        Map<String, Object> userMap = BeanUtil.beanToMap(userDTO, new HashMap<>(),
                CopyOptions.create()
                        .setIgnoreNullValue(true)
                        .setFieldValueEditor((fieldName, fieldValue) -> fieldValue.toString()));
        //存储到Redis
        String tokenKey = LOGIN_USER_KEY + token;
        stringRedisTemplate.opsForHash().putAll(tokenKey, userMap);
        //设置token的过期时间
        stringRedisTemplate.expire(tokenKey, LOGIN_USER_TTL, TimeUnit.MINUTES);

        return Result.ok(token);
    }

    //创建用户
    private User createUserWithPhone(String phone) {
        //创建用户
        User user = new User();
        user.setPhone(phone);
        user.setNickName(SystemConstants.USER_NICK_NAME_PREFIX + RandomUtil.randomNumbers(10));
        //2、保存用户，直接保存到数据库
        save(user);
        return user;
    }
}
