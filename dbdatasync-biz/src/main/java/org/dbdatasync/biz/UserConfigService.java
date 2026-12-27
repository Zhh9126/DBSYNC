/**
 * DBDataSync Copyright 2020-2024 All Rights Reserved.
 */
package org.dbdatasync.biz;

import org.dbdatasync.biz.vo.UserInfoVO;
import org.dbdatasync.parser.model.UserConfig;
import org.dbdatasync.parser.model.UserInfo;

import java.util.List;
import java.util.Map;

/**
 * 用戶配置服務
 *
 * @author AE86
 * @version 1.0.0
 * @date 2022/11/17 0:16
 */
public interface UserConfigService {

    /**
     * 获取登录用户属性KEY
     */
    String CURRENT_USER_NAME = "currentUserName";

    /**
     * 新增用戶(仅管理员可以新增用户)
     *
     * @param params
     */
    String add(Map<String, String> params);

    /**
     * 修改用戶(管理员可以修改所有用户，普通用户只能修改自己)
     *
     * @param params
     */
    String edit(Map<String, String> params);

    /**
     * 删除用戶(仅管理员可以删除普通用户)
     *
     * @param params
     */
    String remove(Map<String, String> params);

    /**
     * 获取登录用户密码
     *
     * @param currentUserName 登录用户
     * @return
     */
    UserInfo getUserInfo(String currentUserName);

    /**
     * 获取登录用户信息VO(管理员可以查看所有用户，普通用户只能查看自己)
     *
     * @param currentUserName 登录用户
     * @param username        查询的用户
     * @return
     */
    UserInfoVO getUserInfoVo(String currentUserName, String username);

    /**
     * 获取所有用户信息VO(系统管理员可以查看所有用户，其他用户只能查看自己)
     *
     * @param currentUserName 登录用户
     * @return
     */
    List<UserInfoVO> getUserInfoAll(String currentUserName);

    /**
     * 获取用户配置
     *
     * @return
     */
    UserConfig getUserConfig();

    /**
     * 获取默认用户(admin)
     *
     * @return
     */
    UserInfo getDefaultUser();

    /**
     * 升级用户密码为 BCrypt 强哈希（登录时平滑迁移旧 SHA1 用户）。
     *
     * @param username     用户名
     * @param passwordHash BCrypt 哈希
     */
    void upgradePasswordHash(String username, String passwordHash);

    /**
     * 单点登录自动开通用户（Wave57-A）：创建普通账号并指定默认角色。
     * 角色仅允许 user（普通用户/operator）或 viewer（只读），其它值按 viewer 处理，绝不创建 admin；
     * 随机密码（不对外暴露，SSO 用户走 IdP/目录认证）；昵称=用户名；
     * 账号已存在时不重复创建也不修改其角色，直接返回现有 roleCode。
     *
     * @param username SSO 映射到的用户名（非空）
     * @param roleCode 默认角色（user / viewer）
     * @return 最终账号角色
     */
    String addSsoUser(String username, String roleCode);
}
