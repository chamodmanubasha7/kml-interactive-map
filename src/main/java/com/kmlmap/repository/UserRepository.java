package com.kmlmap.repository;

import com.kmlmap.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    /** Addresses are stored in lower case, so this comparison is exact. */
    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    List<User> findAllByOrderByCreatedAtAsc();

    @Modifying
    @Query("update User u set u.lastLogin = :time where u.id = :id")
    void recordLogin(@Param("id") long id, @Param("time") Instant time);

    /** Gives the administrator role to the verified accounts listed in APP_ADMIN_EMAILS. */
    @Modifying
    @Query("update User u set u.role = com.kmlmap.entity.User.Role.ADMIN "
            + "where u.email in :emails and u.emailVerified = true and u.role <> com.kmlmap.entity.User.Role.ADMIN")
    int promoteToAdmin(@Param("emails") Collection<String> emails);
}
