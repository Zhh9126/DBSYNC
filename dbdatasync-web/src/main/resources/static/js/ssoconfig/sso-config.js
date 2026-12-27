/*
 * DBDataSync · 单点登录配置（Wave52-B）
 * OIDC / LDAP 配置中心：scLoad / scSave / scTest，复用主框架 doPoster 与全局样式。
 */
(function () {
    'use strict';

    function el(id) {
        return document.getElementById(id);
    }

    function esc(value) {
        var s = value === null || value === undefined ? '' : String(value);
        return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function toggleProvider() {
        var ldap = el('scProvider').value === 'LDAP';
        el('scOidcSection').style.display = ldap ? 'none' : '';
        el('scLdapSection').style.display = ldap ? '' : 'none';
    }

    window.scToggleProvider = toggleProvider;

    function fill(data) {
        el('scEnabled').checked = data.enabled === true;
        el('scProvider').value = String(data.provider || 'OIDC').toUpperCase() === 'LDAP' ? 'LDAP' : 'OIDC';
        el('scAuthorizeUrl').value = data.authorizeUrl || '';
        el('scTokenUrl').value = data.tokenUrl || '';
        el('scUserInfoUrl').value = data.userInfoUrl || '';
        el('scRedirectUri').value = data.redirectUri || '';
        el('scClientId').value = data.clientId || '';
        el('scScope').value = data.scope || '';
        el('scUsernameClaim').value = data.usernameClaim || '';
        el('scStripDomain').checked = data.stripDomain === true;
        el('scAutoProvision').checked = data.autoProvision === true;
        el('scDefaultRole').value = data.defaultRole === 'user' ? 'user' : 'viewer';
        el('scLdapUrl').value = data.ldapUrl || '';
        el('scLdapBaseDn').value = data.ldapBaseDn || '';
        el('scLdapUserFilter').value = data.ldapUserFilter || '';
        el('scLdapBindDn').value = data.ldapBindDn || '';
        var cs = el('scClientSecret');
        cs.value = '';
        cs.placeholder = data.clientSecret ? String(data.clientSecret) : '未设置';
        var bp = el('scLdapBindPassword');
        bp.value = '';
        bp.placeholder = data.ldapBindPassword ? String(data.ldapBindPassword) : '未设置';
        toggleProvider();
        var updatedAt = data.updatedAt || '';
        el('scUpdatedAt').innerHTML = updatedAt
            ? '配置更新于 ' + esc(updatedAt)
            : '尚未保存过单点登录配置';
    }

    window.scLoad = function () {
        doPoster('/sso-config/get', {}, function (res) {
            if (res && res.success) {
                fill(res.data || {});
            }
        });
    };

    window.scSave = function () {
        var cs = el('scClientSecret');
        var hadCs = (cs.placeholder || '').indexOf('****') >= 0;
        if (!cs.value && hadCs && !window.confirm('客户端密钥留空保存将清除已配置的密钥，确定继续？')) {
            return;
        }
        var bp = el('scLdapBindPassword');
        var hadBp = (bp.placeholder || '').indexOf('****') >= 0;
        if (!bp.value && hadBp && !window.confirm('绑定口令留空保存将清除已配置的口令，确定继续？')) {
            return;
        }
        var params = {
            enabled: el('scEnabled').checked ? 'true' : 'false',
            provider: el('scProvider').value,
            authorizeUrl: el('scAuthorizeUrl').value.trim(),
            tokenUrl: el('scTokenUrl').value.trim(),
            userInfoUrl: el('scUserInfoUrl').value.trim(),
            redirectUri: el('scRedirectUri').value.trim(),
            clientId: el('scClientId').value.trim(),
            clientSecret: cs.value.trim(),
            scope: el('scScope').value.trim(),
            usernameClaim: el('scUsernameClaim').value,
            stripDomain: el('scStripDomain').checked ? 'true' : 'false',
            autoProvision: el('scAutoProvision').checked ? 'true' : 'false',
            defaultRole: el('scDefaultRole').value,
            ldapUrl: el('scLdapUrl').value.trim(),
            ldapBaseDn: el('scLdapBaseDn').value.trim(),
            ldapUserFilter: el('scLdapUserFilter').value.trim(),
            ldapBindDn: el('scLdapBindDn').value.trim(),
            ldapBindPassword: bp.value.trim()
        };
        doPoster('/sso-config/save', params, function (res) {
            if (res && res.success) {
                fill(res.data || {});
                if (typeof bootGrowl === 'function') {
                    bootGrowl('单点登录配置已保存', 'success');
                }
            } else if (typeof bootGrowl === 'function') {
                bootGrowl((res && res.message) || '保存失败', 'danger');
            }
        });
    };

    window.scTest = function () {
        var badge = el('scTestBadge');
        badge.style.display = 'inline-block';
        badge.className = 'badge badge-outline';
        badge.textContent = '测试中…';
        badge.title = '';
        doPoster('/sso-config/test', {}, function (res) {
            if (res && res.success) {
                var data = res.data || {};
                if (data.ok) {
                    badge.className = 'badge badge-success';
                    badge.textContent = '连接成功 ' + (data.latencyMillis != null ? data.latencyMillis + ' ms' : '');
                    badge.title = String(data.detail || '');
                } else {
                    badge.className = 'badge badge-error';
                    badge.textContent = '连接失败';
                    badge.title = String(data.error || '未知错误');
                    if (typeof bootGrowl === 'function') {
                        bootGrowl('连接失败：' + String(data.error || '未知错误').substring(0, 120), 'danger');
                    }
                }
            } else {
                badge.className = 'badge badge-error';
                badge.textContent = '测试失败';
                badge.title = (res && res.message) || '';
                if (typeof bootGrowl === 'function') {
                    bootGrowl((res && res.message) || '测试请求失败', 'danger');
                }
            }
        });
    };

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', window.scLoad);
    } else {
        window.scLoad();
    }
})();
