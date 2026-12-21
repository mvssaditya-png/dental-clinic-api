package com.dentalclinic.appointment.availability;

import com.dentalclinic.casesheet.service.EntryException;

public class AvailabilityException extends EntryException {
    public final String code;
    public AvailabilityException(int status, String code, String message) {
        super(status, message);
        this.code = code;
    }
}
