package com.dentalclinic.doctor.service;

import com.dentalclinic.clinic.entity.Clinic;
import com.dentalclinic.clinic.repository.ClinicRepository;
import com.dentalclinic.doctor.dto.CreateDoctorRequest;
import com.dentalclinic.doctor.dto.DoctorResponse;
import com.dentalclinic.doctor.entity.DoctorProfile;
import com.dentalclinic.doctor.repository.DoctorProfileRepository;
import com.dentalclinic.security.entity.Role;
import com.dentalclinic.security.entity.UserRole;
import com.dentalclinic.security.repository.RoleRepository;
import com.dentalclinic.security.repository.UserRoleRepository;
import com.dentalclinic.security.util.SecurityUtils;
import com.dentalclinic.user.entity.AppUser;
import com.dentalclinic.user.entity.UserStatus;
import com.dentalclinic.user.repository.AppUserRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DoctorService {

    private final com.dentalclinic.clinic.service.TenantClinicResolver tenantClinicResolver;

    private final DoctorProfileRepository doctorProfileRepository;
    private final AppUserRepository appUserRepository;
    private final RoleRepository roleRepository;
    private final UserRoleRepository userRoleRepository;
    private final ClinicRepository clinicRepository;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Transactional
    public DoctorResponse createDoctor(
            CreateDoctorRequest request
    ) {

        AppUser currentUser =
                SecurityUtils.getCurrentUser();

        Clinic clinic = resolveClinic(
                currentUser,
                request.getClinicId()
        );

        String phone = request.getPhone();
        if(phone==null||!phone.matches("^[6-9][0-9]{9}$")) throw new com.dentalclinic.casesheet.service.EntryException(400,"Enter a valid 10-digit mobile number");
        jdbc.update("insert into doctor_phone_identity_guard(phone) values (?) on conflict do nothing",phone);
        jdbc.queryForObject("select phone from doctor_phone_identity_guard where phone=? for update",String.class,phone);
        var existing=jdbc.queryForList("select id from app_user where phone=?",UUID.class,phone);
        AppUser reuse=null;
        if(!existing.isEmpty()) {
            if(existing.size()!=1) throw identityConflict();
            reuse=appUserRepository.findById(existing.get(0)).orElseThrow();
            if(reuse.getClinic()==null||!clinic.getId().equals(reuse.getClinic().getId())||reuse.getStatus()!=UserStatus.ACTIVE||doctorProfileRepository.findByUserId(reuse.getId()).isPresent()||!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from user_role ur join role r on r.id=ur.role_id where ur.user_id=? and r.role_code='DOCTOR')",Boolean.class,reuse.getId()))) throw identityConflict();
        }
        String registrationNumber =
                normalizeNullable(
                        request.getRegistrationNumber()
                );

        if (registrationNumber != null &&
                doctorProfileRepository
                        .existsByClinicIdAndRegistrationNumber(
                                clinic.getId(),
                                registrationNumber
                        )) {

            throw new IllegalArgumentException(
                    "A doctor with this registration number already exists"
            );
        }

        /*
         * 1. Create login/account
         */
        AppUser user = reuse;
        if(user==null){
        user = AppUser.builder()
                .clinic(clinic)
                .firstName(request.getFirstName().trim())
                .lastName(
                        normalizeNullable(
                                request.getLastName()
                        )
                )
                .phone(phone)
                .email(
                        normalizeNullable(
                                request.getEmail()
                        )
                )
                .status(UserStatus.ACTIVE)
                .phoneVerified(false)
                .emailVerified(false)
                .build();

        try { user = appUserRepository.saveAndFlush(user); } catch (org.springframework.dao.DataIntegrityViolationException e) { throw identityConflict(); }

        /*
         * 2. Assign DOCTOR role
         */
        Role doctorRole =
                roleRepository
                        .findByRoleCodeAndClinicIdIsNull(
                                "DOCTOR"
                        )
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "DOCTOR role not configured"
                                )
                        );

        UserRole userRole =
                UserRole.builder()
                        .user(user)
                        .role(doctorRole)
                        .assignedBy(currentUser)
                        .build();

        userRoleRepository.save(userRole);
        }

        /*
         * 3. Create professional doctor profile
         */
        DoctorProfile doctor =
                DoctorProfile.builder()
                        .clinic(clinic)
                        .user(user)
                        .registrationNumber(
                                registrationNumber
                        )
                        .qualification(
                                normalizeNullable(
                                        request.getQualification()
                                )
                        )
                        .specialization(
                                normalizeNullable(
                                        request.getSpecialization()
                                )
                        )
                        .designation(
                                normalizeNullable(
                                        request.getDesignation()
                                )
                        )
                        .experienceYears(
                                request.getExperienceYears()
                        )
                        .consultationFee(
                                request.getConsultationFee()
                        )
                        .bio(
                                normalizeNullable(
                                        request.getBio()
                                )
                        )
                        .active(true)
                        .createdBy(currentUser)
                        .updatedBy(currentUser)
                        .build();

        try { doctor = doctorProfileRepository.saveAndFlush(doctor); } catch (org.springframework.dao.DataIntegrityViolationException e) { throw new com.dentalclinic.casesheet.service.EntryException(409,"Doctor details conflict with an existing record. Check the details before trying again."); }

        return mapToResponse(doctor);
    }

    private Clinic resolveClinic(AppUser currentUser, java.util.UUID requestedClinicId) {
        var clinic=tenantClinicResolver.resolve(currentUser, requestedClinicId, "clinicId is required for platform users");
        if(requestedClinicId!=null&&!requestedClinicId.equals(clinic.getId())) throw new com.dentalclinic.casesheet.service.EntryException(404,"Clinic not found");
        return clinic;
    }

    private DoctorResponse mapToResponse(
            DoctorProfile doctor
    ) {

        AppUser user = doctor.getUser();

        return DoctorResponse.builder()
                .id(doctor.getId())
                .userId(user.getId())
                .clinicId(
                        doctor.getClinic().getId()
                )
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .phone(user.getPhone())
                .email(user.getEmail())
                .registrationNumber(
                        doctor.getRegistrationNumber()
                )
                .qualification(
                        doctor.getQualification()
                )
                .specialization(
                        doctor.getSpecialization()
                )
                .designation(
                        doctor.getDesignation()
                )
                .experienceYears(
                        doctor.getExperienceYears()
                )
                .consultationFee(
                        doctor.getConsultationFee()
                )
                .bio(doctor.getBio())
                .active(doctor.getActive())
                .createdAt(doctor.getCreatedAt())
                .build();
    }

    private com.dentalclinic.casesheet.service.EntryException identityConflict(){return new com.dentalclinic.casesheet.service.EntryException(409,"This account cannot be added as a doctor. Check the details or contact an administrator.");}
    private String normalizeNullable(
            String value
    ) {

        if (value == null) {
            return null;
        }

        String trimmed = value.trim();

        return trimmed.isEmpty()
                ? null
                : trimmed;
    }

    @Transactional(readOnly = true)
    public List<DoctorResponse> getDoctors(
            UUID requestedClinicId
    ) {

        AppUser currentUser =
                SecurityUtils.getCurrentUser();

        Clinic clinic = resolveClinic(
                currentUser,
                requestedClinicId
        );

        return doctorProfileRepository
                .findActiveDoctorsByClinicId(
                        clinic.getId()
                )
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public DoctorResponse getDoctorById(
            UUID doctorId,
            UUID requestedClinicId
    ) {

        AppUser currentUser =
                SecurityUtils.getCurrentUser();

        Clinic clinic = resolveClinic(
                currentUser,
                requestedClinicId
        );

        DoctorProfile doctor =
                doctorProfileRepository
                        .findByIdAndClinicIdWithDetails(
                                doctorId,
                                clinic.getId()
                        )
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Doctor not found"
                                )
                        );

        return mapToResponse(doctor);
    }
}