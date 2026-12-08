package tn.hotel.reservation.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import tn.hotel.reservation.repository.ClientRepository;

/**
 * Crée au démarrage un compte par acteur s'il n'existe pas encore :
 * un ADMIN, un RECEPTIONNISTE, et le compte CLIENT du client de démonstration (seed V1).
 * Les mots de passe viennent de l'environnement ; un mot de passe vide désactive la création.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthBootstrap implements ApplicationRunner {

    private final UserRepository userRepository;
    private final ClientRepository clientRepository;
    private final AuthService authService;

    @Value("${auth.bootstrap.admin.username:admin}")
    private String adminUsername;
    @Value("${auth.bootstrap.admin.password:}")
    private String adminPassword;

    @Value("${auth.bootstrap.receptionist.username:reception}")
    private String receptionUsername;
    @Value("${auth.bootstrap.receptionist.password:}")
    private String receptionPassword;

    @Value("${auth.bootstrap.demo-client.email:foulen@example.tn}")
    private String demoClientEmail;
    @Value("${auth.bootstrap.demo-client.password:}")
    private String demoClientPassword;

    @Override
    public void run(ApplicationArguments args) {
        createStaff(adminUsername, adminPassword, Role.ADMIN);
        createStaff(receptionUsername, receptionPassword, Role.RECEPTIONNISTE);
        createDemoClient();
    }

    private void createStaff(String username, String password, Role role) {
        if (password == null || password.isBlank()) {
            log.warn("No default password configured for the {} account '{}': not created", role, username);
            return;
        }
        if (!userRepository.existsByUsernameIgnoreCase(username)) {
            authService.save(username, password, role, null);
            log.info("Default {} account '{}' created", role, username);
        }
    }

    private void createDemoClient() {
        if (demoClientPassword == null || demoClientPassword.isBlank()
                || userRepository.existsByUsernameIgnoreCase(demoClientEmail)) {
            return;
        }
        clientRepository.findByEmail(demoClientEmail)
                .filter(c -> !userRepository.existsByClientId(c.getId()))
                .ifPresent(c -> {
                    authService.save(demoClientEmail, demoClientPassword, Role.CLIENT, c.getId());
                    log.info("Default CLIENT account '{}' created", demoClientEmail);
                });
    }
}
