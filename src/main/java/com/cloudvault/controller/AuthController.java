package com.cloudvault.controller;

import com.cloudvault.model.User;
import com.cloudvault.repository.UserRepository;
import com.cloudvault.security.JwtUtils;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{3,50}$");

    @Autowired
    UserRepository userRepository;

    @Autowired
    PasswordEncoder encoder;

    @Autowired
    JwtUtils jwtUtils;

    @Value("${app.auth.allow-registration:true}")
    private boolean allowRegistration;

    @Value("${app.auth.invite-code:}")
    private String inviteCode;

    @PostMapping("/register")
    public ResponseEntity<?> registerUser(@RequestBody AuthRequest request) {
        if (!allowRegistration) {
            return ResponseEntity.status(403).body("Error: Public registration is disabled.");
        }
        if (inviteCode != null && !inviteCode.isBlank()) {
            if (request.getInviteCode() == null || !inviteCode.equals(request.getInviteCode())) {
                return ResponseEntity.status(403).body("Error: Valid invite code is required.");
            }
        }
        if (request.getUsername() == null || !USERNAME_PATTERN.matcher(request.getUsername()).matches()) {
            return ResponseEntity.badRequest().body("Error: Username must be 3-50 alphanumeric, '.', '_', or '-' characters.");
        }
        if (request.getPassword() == null || request.getPassword().length() < 8 || request.getPassword().length() > 128) {
            return ResponseEntity.badRequest().body("Error: Password must be between 8 and 128 characters.");
        }
        if (userRepository.existsByUsername(request.getUsername())) {
            return ResponseEntity.badRequest().body("Error: Username is already taken!");
        }

        User user = User.builder()
                .username(request.getUsername())
                .password(encoder.encode(request.getPassword()))
                .role("ROLE_USER")
                .build();

        userRepository.save(user);
        return ResponseEntity.ok("User registered successfully!");
    }

    @PostMapping("/login")
    public ResponseEntity<?> authenticateUser(@RequestBody AuthRequest request) {
        if (request.getUsername() == null || request.getPassword() == null) {
            return ResponseEntity.status(401).body("Error: Invalid credentials");
        }
        User user = userRepository.findByUsername(request.getUsername()).orElse(null);
        if (user == null || !encoder.matches(request.getPassword(), user.getPassword())) {
            return ResponseEntity.status(401).body("Error: Invalid credentials");
        }

        String jwt = jwtUtils.generateToken(user.getUsername());
        return ResponseEntity.ok(Map.of("token", jwt, "username", user.getUsername()));
    }
}

@Data
class AuthRequest {
    private String username;
    private String password;
    private String inviteCode;
}
