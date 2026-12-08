package tn.hotel.reservation.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.hotel.reservation.auth.AuthDtos.*;
import tn.hotel.reservation.dto.ClientDto;
import tn.hotel.reservation.dto.ClientInputDto;
import tn.hotel.reservation.exception.BadRequestException;
import tn.hotel.reservation.exception.ConflictException;
import tn.hotel.reservation.exception.ForbiddenException;
import tn.hotel.reservation.exception.ResourceNotFoundException;
import tn.hotel.reservation.exception.UnauthorizedException;
import tn.hotel.reservation.repository.ClientRepository;
import tn.hotel.reservation.service.ClientService;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final String BAD_CREDENTIALS = "Invalid username or password";

    private final UserRepository userRepository;
    private final ClientRepository clientRepository;
    private final ClientService clientService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    /** Haché factice : le temps de réponse ne révèle pas si l'identifiant existe. */
    private String dummyHash;

    @Transactional
    public TokenResponse login(LoginRequest request) {
        UserEntity user = userRepository.findByUsernameIgnoreCase(normalize(request.username())).orElse(null);
        if (user == null) {
            passwordEncoder.matches(request.password(), dummyHash());
            throw new UnauthorizedException(BAD_CREDENTIALS);
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash()) || !user.isEnabled()) {
            throw new UnauthorizedException(BAD_CREDENTIALS);
        }
        user.setLastLoginAt(LocalDateTime.now());
        log.info("Login {} ({})", user.getUsername(), user.getRole());
        return token(user);
    }

    /** Inscription en ligne : crée le client et son compte CLIENT, puis connecte directement. */
    @Transactional
    public TokenResponse register(RegisterRequest request) {
        String username = normalize(request.email());
        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw new ConflictException("An account already exists for '" + username + "'");
        }
        ClientDto client = clientService.createClient(ClientInputDto.builder()
                .firstName(request.firstName())
                .lastName(request.lastName())
                .email(username)
                .phone(request.phone())
                .build());
        UserEntity user = save(username, request.password(), Role.CLIENT, client.getId());
        user.setLastLoginAt(LocalDateTime.now());
        return token(user);
    }

    @Transactional(readOnly = true)
    public UserDto me() {
        return UserDto.of(currentEntity());
    }

    @Transactional
    public void changePassword(ChangePasswordRequest request) {
        UserEntity user = currentEntity();
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new UnauthorizedException("Current password is incorrect");
        }
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
    }

    /** ADMIN : tout compte. RECEPTIONNISTE : compte CLIENT d'un client existant uniquement. */
    @Transactional
    public UserDto createUser(CreateUserRequest request) {
        AccessGuard.CurrentUser caller = AccessGuard.requireUser();
        if (caller.role() != Role.ADMIN && request.role() != Role.CLIENT) {
            throw new ForbiddenException("Only an ADMIN can create staff accounts");
        }
        if (request.role() == Role.CLIENT) {
            if (request.clientId() == null) {
                throw new BadRequestException("clientId is required for a CLIENT account");
            }
            if (!clientRepository.existsById(request.clientId())) {
                throw new ResourceNotFoundException("Client not found with ID: " + request.clientId());
            }
            if (userRepository.existsByClientId(request.clientId())) {
                throw new ConflictException("This client already has an account");
            }
        } else if (request.clientId() != null) {
            throw new BadRequestException("clientId is only allowed for a CLIENT account");
        }
        String username = normalize(request.username());
        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw new ConflictException("Username '" + username + "' is already taken");
        }
        UserEntity user = save(username, request.password(), request.role(), request.clientId());
        log.info("{} created account {} ({})", caller.username(), user.getUsername(), user.getRole());
        return UserDto.of(user);
    }

    @Transactional(readOnly = true)
    public List<UserDto> listUsers() {
        requireAdmin();
        return userRepository.findAllByOrderByRoleAscUsernameAsc().stream().map(UserDto::of).toList();
    }

    @Transactional
    public UserDto setEnabled(UUID userId, boolean enabled) {
        AccessGuard.CurrentUser caller = requireAdmin();
        if (caller.userId().equals(userId) && !enabled) {
            throw new ConflictException("You cannot disable your own account");
        }
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + userId));
        user.setEnabled(enabled);
        return UserDto.of(user);
    }

    /** Utilisé aussi par AuthBootstrap pour les comptes par défaut. */
    @Transactional
    public UserEntity save(String username, String rawPassword, Role role, UUID clientId) {
        return userRepository.save(UserEntity.builder()
                .username(normalize(username))
                .passwordHash(passwordEncoder.encode(rawPassword))
                .role(role)
                .clientId(clientId)
                .build());
    }

    private AccessGuard.CurrentUser requireAdmin() {
        AccessGuard.CurrentUser caller = AccessGuard.requireUser();
        if (caller.role() != Role.ADMIN) {
            throw new ForbiddenException("Reserved to ADMIN");
        }
        return caller;
    }

    private UserEntity currentEntity() {
        AccessGuard.CurrentUser caller = AccessGuard.requireUser();
        return userRepository.findById(caller.userId())
                .filter(UserEntity::isEnabled)
                .orElseThrow(() -> new UnauthorizedException("Account no longer active"));
    }

    private TokenResponse token(UserEntity user) {
        return new TokenResponse(jwtService.issue(user), "Bearer", jwtService.ttlSeconds(), UserDto.of(user));
    }

    private String dummyHash() {
        if (dummyHash == null) {
            dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
        }
        return dummyHash;
    }

    static String normalize(String username) {
        return username == null ? null : username.trim().toLowerCase(Locale.ROOT);
    }
}
