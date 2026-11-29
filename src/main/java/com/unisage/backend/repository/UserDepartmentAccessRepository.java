package com.unisage.backend.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.unisage.backend.entity.UserDepartmentAccess;

@Repository
public interface UserDepartmentAccessRepository
        extends JpaRepository<UserDepartmentAccess, UserDepartmentAccess.UserDepartmentAccessId> {

    @Query("SELECT COUNT(u) > 0 FROM UserDepartmentAccess u WHERE u.user.id = :userId AND u.department.id = :departmentId")
    boolean existsByUserIdAndDepartmentId(@Param("userId") UUID userId, @Param("departmentId") UUID departmentId);

    @Query("SELECT u.accessLevel.level FROM UserDepartmentAccess u WHERE u.user.id = :userId AND u.department.id = :departmentId")
    Optional<Integer> findAccessLevel(@Param("userId") UUID userId, @Param("departmentId") UUID departmentId);

    @Query("SELECT u FROM UserDepartmentAccess u WHERE u.user.id = :userId")
    List<UserDepartmentAccess> findByUserId(@Param("userId") UUID userId);

    /** The grants of a page of users, with what the admin list shows about each. */
    @Query("SELECT u FROM UserDepartmentAccess u JOIN FETCH u.department LEFT JOIN FETCH u.accessLevel "
            + "WHERE u.user.id IN :userIds")
    List<UserDepartmentAccess> findByUserIds(@Param("userIds") Collection<UUID> userIds);

    @Query("SELECT u FROM UserDepartmentAccess u WHERE u.department.id = :departmentId")
    List<UserDepartmentAccess> findByDepartmentId(@Param("departmentId") UUID departmentId);

    @Modifying
    @Query("DELETE FROM UserDepartmentAccess u WHERE u.user.id = :userId AND u.department.id = :departmentId")
    int deleteByUserIdAndDepartmentId(@Param("userId") UUID userId, @Param("departmentId") UUID departmentId);

    @Modifying
    @Query("DELETE FROM UserDepartmentAccess u WHERE u.user.id = :userId")
    int deleteByUserId(@Param("userId") UUID userId);
}
