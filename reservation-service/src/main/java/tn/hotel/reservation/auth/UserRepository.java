package tn.hotel.reservation.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {
    Optional<UserEntity> findByUsernameIgnoreCase(String username);

    boolean existsByUsernameIgnoreCase(String username);

    boolean existsByClientId(UUID clientId);

    boolean existsByRole(Role role);

    List<UserEntity> findAllByOrderByRoleAscUsernameAsc();
}
