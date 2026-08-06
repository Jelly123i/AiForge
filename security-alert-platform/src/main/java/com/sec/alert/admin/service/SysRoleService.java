package com.sec.alert.admin.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sec.alert.admin.entity.SysRoleEntity;
import com.sec.alert.admin.mapper.SysRoleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SysRoleService extends ServiceImpl<SysRoleMapper, SysRoleEntity> {
    private final JdbcTemplate jdbcTemplate;

    public List<String> rolesForUser(Long userId) {
        if (userId == null) return List.of();
        return jdbcTemplate.queryForList("""
                SELECT r.role_code
                  FROM sec_sys_role r
                  JOIN sec_sys_user_role ur ON ur.role_id = r.id
                 WHERE ur.user_id = ? AND ur.deleted = 0 AND r.deleted = 0 AND r.status = 1
                """, String.class, userId);
    }

    public boolean hasRole(Long userId, String roleCode) {
        return rolesForUser(userId).stream().anyMatch(roleCode::equalsIgnoreCase);
    }

    public void ensureUserRole(Long userId, Long roleId) {
        if (userId == null || roleId == null) return;
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM sec_sys_user_role
                 WHERE user_id = ? AND role_id = ? AND deleted = 0
                """, Long.class, userId, roleId);
        if (count != null && count > 0) return;
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                INSERT INTO sec_sys_user_role (id, user_id, role_id, create_time, update_time, deleted)
                VALUES (?, ?, ?, ?, ?, 0)
                """, IdWorker.getId(), userId, roleId, now, now);
    }
}
