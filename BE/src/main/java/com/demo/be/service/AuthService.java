package com.demo.be.service;

import com.demo.be.dto.request.ChangePasswordRequest;
import com.demo.be.dto.request.CreateUserRequest;
import com.demo.be.dto.request.LoginRequest;
import com.demo.be.dto.request.RefreshTokenRequest;
import com.demo.be.dto.request.RegisterRequest;
import com.demo.be.dto.request.UpdateProfileRequest;
import com.demo.be.dto.response.AuthResponse;
import com.demo.be.dto.response.UserProfileResponse;
import com.demo.be.dto.response.UserSummaryResponse;
import com.demo.be.exception.BadRequestException;
import com.demo.be.exception.ResourceNotFoundException;
import com.demo.be.model.*;
import com.demo.be.repository.*;
import com.demo.be.security.JwtService;
import com.demo.be.security.UserPrincipal;
import com.demo.be.dto.request.ForgotPasswordRequest;
import com.demo.be.email.service.EmailService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PatientRepository patientRepository;
    private final DoctorRepository doctorRepository;
    private final EmployeeRepository employeeRepository;
    private final SpecialtyRepository specialtyRepository;
    private final PersonRepository personRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final EmailService emailService;

    @Value("${app.frontend-url:http://localhost:4200}")
    private String frontendUrl;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (userRepository.existsByUsername(request.getUsername().trim())) {
            throw new BadRequestException("Tên đăng nhập đã tồn tại trong hệ thống");
        }

        if (userRepository.existsByEmail(request.getEmail().trim())) {
            throw new BadRequestException("Email đã được đăng ký trong hệ thống");
        }

        String nationalId = request.getNationalId() != null && !request.getNationalId().isBlank()
                ? request.getNationalId().trim() : null;
        if (nationalId != null && personRepository.findByNationalId(nationalId).isPresent()) {
            throw new BadRequestException("CCCD đã được sử dụng");
        }

        // 1. Tạo hồ sơ Bệnh nhân (Patient kế thừa Person)
        Patient patient = Patient.builder()
                .fullName(request.getFullName().trim())
                .gender(request.getGender())
                .dateOfBirth(request.getDateOfBirth())
                .address(request.getAddress())
                .nationalId(nationalId)
                .bloodGroup(request.getBloodGroup())
                .emergencyContactName(request.getEmergencyContactName())
                .emergencyContactPhone(request.getEmergencyContactPhone())
                .build();
        patient = patientRepository.save(patient);

        // 2. Lấy hoặc tạo vai trò ROLE_PATIENT
        Role patientRole = roleRepository.findByName("ROLE_PATIENT")
                .orElseGet(() -> roleRepository.save(Role.builder()
                        .name("ROLE_PATIENT")
                        .description("Bệnh nhân sử dụng dịch vụ khám chữa bệnh")
                        .build()));

        // 3. Tạo tài khoản User
        User user = User.builder()
                .username(request.getUsername().trim())
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .email(request.getEmail().trim())
                .phoneNumber(request.getPhoneNumber())
                .status("ACTIVE")
                .person(patient)
                .build();
        user.addRole(patientRole);
        user = userRepository.save(user);

        // 4. Sinh Token và RefreshToken
        UserPrincipal userPrincipal = UserPrincipal.create(user);
        String accessToken = jwtService.generateToken(userPrincipal);
        String refreshToken = jwtService.generateRefreshToken(userPrincipal);

        saveRefreshToken(user, refreshToken);

        return buildAuthResponse(user, accessToken, refreshToken);
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.getUsername().trim(), request.getPassword())
        );

        SecurityContextHolder.getContext().setAuthentication(authentication);
        UserPrincipal userPrincipal = (UserPrincipal) authentication.getPrincipal();

        User user = userRepository.findByUsername(userPrincipal.getUsername())
                .orElseThrow(() -> new ResourceNotFoundException("User", "username", userPrincipal.getUsername()));

        if (!"ACTIVE".equalsIgnoreCase(user.getStatus())) {
            throw new BadRequestException("Tài khoản của bạn đã bị khóa hoặc chưa kích hoạt");
        }

        String accessToken = jwtService.generateToken(userPrincipal);
        String refreshToken = jwtService.generateRefreshToken(userPrincipal);

        saveRefreshToken(user, refreshToken);

        return buildAuthResponse(user, accessToken, refreshToken);
    }

    @Transactional
    public AuthResponse refreshToken(RefreshTokenRequest request) {
        String tokenStr = request.getRefreshToken();
        if (!jwtService.isRefreshToken(tokenStr)) {
            throw new BadRequestException("Refresh token không hợp lệ hoặc đã hết hạn, vui lòng đăng nhập lại");
        }
        RefreshToken refreshToken = refreshTokenRepository.findByToken(tokenStr)
                .orElseThrow(() -> new BadRequestException("Refresh token không hợp lệ hoặc không tồn tại"));

        if (Boolean.TRUE.equals(refreshToken.getRevoked())) {
            throw new BadRequestException("Refresh token này đã bị thu hồi");
        }

        if (refreshToken.getExpiryDate().isBefore(LocalDateTime.now())) {
            throw new BadRequestException("Refresh token đã hết hạn, vui lòng đăng nhập lại");
        }

        User user = refreshToken.getUser();
        UserPrincipal userPrincipal = UserPrincipal.create(user);
        if (!userPrincipal.isEnabled() || !userPrincipal.isAccountNonLocked()) {
            throw new BadRequestException("Tài khoản đã bị khoá hoặc ngừng hoạt động");
        }

        String newAccessToken = jwtService.generateToken(userPrincipal);
        String newRefreshToken = jwtService.generateRefreshToken(userPrincipal);

        // Cập nhật lại refresh token
        refreshToken.setRevoked(true);
        refreshTokenRepository.save(refreshToken);

        saveRefreshToken(user, newRefreshToken);

        return buildAuthResponse(user, newAccessToken, newRefreshToken);
    }

    @Transactional
    public void logout(UserPrincipal currentUser) {
        if (currentUser != null && currentUser.getUser() != null) {
            refreshTokenRepository.deleteByUser(currentUser.getUser());
        }
    }

    @Transactional(readOnly = true)
    public UserSummaryResponse getCurrentUser(UserPrincipal currentUser) {
        if (currentUser == null) {
            throw new BadRequestException("Chưa đăng nhập");
        }

        User user = userRepository.findByUsername(currentUser.getUsername())
                .orElseThrow(() -> new ResourceNotFoundException("User", "username", currentUser.getUsername()));

        return mapToUserSummary(user);
    }

    @Transactional
    public UserSummaryResponse createUser(CreateUserRequest request) {
        if (userRepository.existsByUsername(request.getUsername().trim())) {
            throw new BadRequestException("Tên đăng nhập đã tồn tại trong hệ thống");
        }

        if (userRepository.existsByEmail(request.getEmail().trim())) {
            throw new BadRequestException("Email đã được đăng ký trong hệ thống");
        }

        String nationalId = request.getNationalId() != null && !request.getNationalId().isBlank()
                ? request.getNationalId().trim() : null;
        if (nationalId != null && personRepository.findByNationalId(nationalId).isPresent()) {
            throw new BadRequestException("CCCD đã được sử dụng");
        }

        List<String> roleNames = request.getRoles();
        if (roleNames == null || roleNames.isEmpty()) {
            roleNames = List.of("ROLE_STAFF");
        }

        boolean hasLabTechRole = roleNames.stream()
                .anyMatch(r -> "LAB_TECH".equalsIgnoreCase(r) || "ROLE_LAB_TECH".equalsIgnoreCase(r));
        if (hasLabTechRole) {
            throw new BadRequestException("Không tạo tài khoản Kỹ thuật viên (LAB_TECH) qua API tạo người dùng chung. Vui lòng tạo tại trang Quản lý kỹ thuật viên.");
        }

        Person person;
        boolean isDoctor = roleNames.contains("ROLE_DOCTOR");

        if (isDoctor) {
            Specialty specialty = null;
            if (request.getSpecialtyId() != null) {
                specialty = specialtyRepository.findById(request.getSpecialtyId()).orElse(null);
            }

            Doctor doctor = Doctor.builder()
                    .fullName(request.getFullName().trim())
                    .gender(request.getGender())
                    .dateOfBirth(request.getDateOfBirth())
                    .address(request.getAddress())
                    .nationalId(nationalId)
                    .employeeCode(request.getEmployeeCode())
                    .position("Bác sĩ chuyên khoa")
                    .academicTitle(request.getAcademicTitle())
                    .yearsOfExperience(request.getYearsOfExperience())
                    .biography(request.getBiography())
                    .specialty(specialty)
                    .build();
            person = doctorRepository.save(doctor);
        } else {
            Employee employee = Employee.builder()
                    .fullName(request.getFullName().trim())
                    .gender(request.getGender())
                    .dateOfBirth(request.getDateOfBirth())
                    .address(request.getAddress())
                    .nationalId(nationalId)
                    .employeeCode(request.getEmployeeCode())
                    .position(request.getPosition() != null ? request.getPosition() : "Nhân viên tiếp đón")
                    .build();
            person = employeeRepository.save(employee);
        }

        User user = User.builder()
                .username(request.getUsername().trim())
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .email(request.getEmail().trim())
                .phoneNumber(request.getPhoneNumber())
                .status("ACTIVE")
                .person(person)
                .build();

        for (String roleName : roleNames) {
            String formattedRole = roleName.startsWith("ROLE_") ? roleName : "ROLE_" + roleName;
            Role role = roleRepository.findByName(formattedRole)
                    .orElseGet(() -> roleRepository.save(Role.builder().name(formattedRole).description(formattedRole).build()));
            user.addRole(role);
        }

        user = userRepository.save(user);

        return mapToUserSummary(user);
    }

    private void saveRefreshToken(User user, String token) {
        RefreshToken refreshToken = RefreshToken.builder()
                .token(token)
                .user(user)
                .expiryDate(LocalDateTime.now().plusSeconds(jwtService.getRefreshExpirationTime() / 1000))
                .revoked(false)
                .build();
        refreshTokenRepository.save(refreshToken);
    }

    private AuthResponse buildAuthResponse(User user, String accessToken, String refreshToken) {
        return AuthResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .tokenType("Bearer")
                .expiresIn(jwtService.getExpirationTime() / 1000)
                .user(mapToUserSummary(user))
                .build();
    }

    private UserSummaryResponse mapToUserSummary(User user) {
        List<String> roles = user.getUserRoles().stream()
                .map(ur -> ur.getRole().getName())
                .collect(Collectors.toList());

        String fullName = user.getPerson() != null ? user.getPerson().getFullName() : user.getUsername();
        String avatarUrl = user.getPerson() != null ? user.getPerson().getAvatarUrl() : null;
        Long personId = user.getPerson() != null ? user.getPerson().getId() : null;
        String position = null;
        String department = null;
        if (user.getPerson() instanceof Employee employee) {
            position = employee.getPosition();
        }
        if (user.getPerson() instanceof LabTechnician technician) {
            department = technician.getDepartment();
        }

        return UserSummaryResponse.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .fullName(fullName)
                .phoneNumber(user.getPhoneNumber())
                .avatarUrl(avatarUrl)
                .status(user.getStatus())
                .personId(personId)
                .position(position)
                .department(department)
                .roles(roles)
                .build();
    }

    @Transactional
    public void changePassword(UserPrincipal currentUser, ChangePasswordRequest request) {
        if (currentUser == null) {
            throw new BadRequestException("Chưa đăng nhập");
        }

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new BadRequestException("Mật khẩu xác nhận không khớp với mật khẩu mới");
        }

        User user = userRepository.findByUsername(currentUser.getUsername())
                .orElseThrow(() -> new ResourceNotFoundException("User", "username", currentUser.getUsername()));

        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPasswordHash())) {
            throw new BadRequestException("Mật khẩu hiện tại không chính xác");
        }

        if (passwordEncoder.matches(request.getNewPassword(), user.getPasswordHash())) {
            throw new BadRequestException("Mật khẩu mới không được trùng với mật khẩu hiện tại");
        }

        user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
        // Mọi token cấp trước thời điểm này (kể cả phiên hiện tại) không còn dùng được
        user.setPasswordChangedAt(LocalDateTime.now());
        userRepository.save(user);

        refreshTokenRepository.deleteByUser(user);
    }

    /**
     * Quên mật khẩu: tạo mật khẩu ngẫu nhiên mới và gửi về email của tài khoản.
     * Không báo cho client biết email có tồn tại hay không, để tránh dò tìm tài khoản.
     */
    @Transactional
    public void forgotPassword(ForgotPasswordRequest request) {
        String email = request.getEmail().trim();
        User user = userRepository.findByEmail(email).orElse(null);

        if (user == null) {
            log.info("Yêu cầu quên mật khẩu cho email không tồn tại: {}", email);
            return;
        }
        if (!"ACTIVE".equalsIgnoreCase(user.getStatus())) {
            log.info("Bỏ qua quên mật khẩu: tài khoản {} không ở trạng thái ACTIVE", user.getUsername());
            return;
        }

        String newPassword = generateRandomPassword();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(LocalDateTime.now());
        userRepository.save(user);
        refreshTokenRepository.deleteByUser(user);

        String fullName = user.getPerson() != null ? user.getPerson().getFullName() : user.getUsername();
        Map<String, Object> variables = new HashMap<>();
        variables.put("fullName", fullName);
        variables.put("username", user.getUsername());
        variables.put("newPassword", newPassword);
        variables.put("loginUrl", frontendUrl + "/login");

        emailService.sendHtmlMail(user.getEmail(), "[SmartClinic] Cấp lại mật khẩu tài khoản",
                "forgot-password", variables);
    }

    private String generateRandomPassword() {
        // Bỏ các ký tự dễ nhầm (0/O, 1/l/I)
        String upper = "ABCDEFGHJKLMNPQRSTUVWXYZ";
        String lower = "abcdefghijkmnpqrstuvwxyz";
        String digits = "23456789";
        String special = "@#$%";
        String all = upper + lower + digits + special;

        List<Character> chars = new ArrayList<>();
        chars.add(upper.charAt(SECURE_RANDOM.nextInt(upper.length())));
        chars.add(lower.charAt(SECURE_RANDOM.nextInt(lower.length())));
        chars.add(digits.charAt(SECURE_RANDOM.nextInt(digits.length())));
        chars.add(special.charAt(SECURE_RANDOM.nextInt(special.length())));
        while (chars.size() < 10) {
            chars.add(all.charAt(SECURE_RANDOM.nextInt(all.length())));
        }
        Collections.shuffle(chars, SECURE_RANDOM);

        StringBuilder sb = new StringBuilder();
        chars.forEach(sb::append);
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getProfile(UserPrincipal currentUser) {
        if (currentUser == null) {
            throw new BadRequestException("Chưa đăng nhập");
        }

        User user = userRepository.findByUsername(currentUser.getUsername())
                .orElseThrow(() -> new ResourceNotFoundException("User", "username", currentUser.getUsername()));

        return mapToUserProfile(user);
    }

    @Transactional
    public UserProfileResponse updateProfile(UserPrincipal currentUser, UpdateProfileRequest request) {
        if (currentUser == null) {
            throw new BadRequestException("Chưa đăng nhập");
        }

        User user = userRepository.findByUsername(currentUser.getUsername())
                .orElseThrow(() -> new ResourceNotFoundException("User", "username", currentUser.getUsername()));

        if (request.getEmail() != null && !request.getEmail().trim().isEmpty()) {
            String newEmail = request.getEmail().trim();
            if (userRepository.existsByEmailAndIdNot(newEmail, user.getId())) {
                throw new BadRequestException("Email đã được sử dụng bởi một tài khoản khác trong hệ thống");
            }
            user.setEmail(newEmail);
        }

        if (request.getPhoneNumber() != null) {
            user.setPhoneNumber(request.getPhoneNumber().trim());
        }

        Person person = user.getPerson();
        if (person == null) {
            person = Person.builder()
                    .fullName(request.getFullName() != null ? request.getFullName().trim() : user.getUsername())
                    .gender(request.getGender())
                    .dateOfBirth(request.getDateOfBirth())
                    .address(request.getAddress())
                    .avatarUrl(request.getAvatarUrl())
                    .build();
            person = personRepository.save(person);
            user.setPerson(person);
        } else {
            if (request.getFullName() != null && !request.getFullName().trim().isEmpty()) {
                person.setFullName(request.getFullName().trim());
            }
            if (request.getGender() != null) {
                person.setGender(request.getGender());
            }
            if (request.getDateOfBirth() != null) {
                person.setDateOfBirth(request.getDateOfBirth());
            }
            if (request.getAddress() != null) {
                person.setAddress(request.getAddress());
            }
            if (request.getAvatarUrl() != null) {
                person.setAvatarUrl(request.getAvatarUrl());
            }

            if (person instanceof Doctor doctor) {
                if (request.getAcademicTitle() != null) {
                    doctor.setAcademicTitle(request.getAcademicTitle());
                }
                if (request.getYearsOfExperience() != null) {
                    doctor.setYearsOfExperience(request.getYearsOfExperience());
                }
                if (request.getBiography() != null) {
                    doctor.setBiography(request.getBiography());
                }
                doctorRepository.save(doctor);
            } else if (person instanceof Patient patient) {
                if (request.getBloodGroup() != null) {
                    patient.setBloodGroup(request.getBloodGroup());
                }
                if (request.getAllergies() != null) {
                    patient.setAllergies(request.getAllergies());
                }
                if (request.getEmergencyContactName() != null) {
                    patient.setEmergencyContactName(request.getEmergencyContactName());
                }
                if (request.getEmergencyContactPhone() != null) {
                    patient.setEmergencyContactPhone(request.getEmergencyContactPhone());
                }
                patientRepository.save(patient);
            } else if (person instanceof Employee employee) {
                employeeRepository.save(employee);
            } else {
                personRepository.save(person);
            }
        }

        user = userRepository.save(user);
        return mapToUserProfile(user);
    }

    private UserProfileResponse mapToUserProfile(User user) {
        List<String> roles = user.getUserRoles().stream()
                .map(ur -> ur.getRole().getName())
                .collect(Collectors.toList());

        Person person = user.getPerson();

        UserProfileResponse.UserProfileResponseBuilder builder = UserProfileResponse.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .phoneNumber(user.getPhoneNumber())
                .status(user.getStatus())
                .roles(roles);

        if (person != null) {
            builder.personId(person.getId())
                    .fullName(person.getFullName())
                    .gender(person.getGender())
                    .dateOfBirth(person.getDateOfBirth())
                    .address(person.getAddress())
                    .nationalId(person.getNationalId())
                    .avatarUrl(person.getAvatarUrl());

            if (person instanceof Doctor doctor) {
                builder.employeeCode(doctor.getEmployeeCode())
                        .position(doctor.getPosition())
                        .academicTitle(doctor.getAcademicTitle())
                        .yearsOfExperience(doctor.getYearsOfExperience())
                        .biography(doctor.getBiography());
                if (doctor.getSpecialty() != null) {
                    builder.specialtyId(doctor.getSpecialty().getId())
                            .specialtyName(doctor.getSpecialty().getName());
                }
            } else if (person instanceof LabTechnician labTech) {
                builder.employeeCode(labTech.getEmployeeCode())
                        .position(labTech.getPosition())
                        .department(labTech.getDepartment());
            } else if (person instanceof Employee employee) {
                builder.employeeCode(employee.getEmployeeCode())
                        .position(employee.getPosition());
            }

            if (person instanceof Patient patient) {
                builder.bloodGroup(patient.getBloodGroup())
                        .allergies(patient.getAllergies())
                        .medicalHistorySummary(patient.getMedicalHistorySummary())
                        .emergencyContactName(patient.getEmergencyContactName())
                        .emergencyContactPhone(patient.getEmergencyContactPhone());
            }
        }

        return builder.build();
    }
}
