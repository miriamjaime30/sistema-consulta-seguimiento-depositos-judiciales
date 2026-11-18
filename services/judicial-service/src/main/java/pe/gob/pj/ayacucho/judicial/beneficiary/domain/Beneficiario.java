package pe.gob.pj.ayacucho.judicial.beneficiary.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'beneficiario'.
 * Representa a los justiciables destinatarios de depósitos judiciales.
 * La cuenta de acceso en Identity Service se asocia mediante 'idUsuario' (UUID lógico sin FK cruzada).
 */
@Entity
@Table(name = "beneficiario")
public class Beneficiario {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_beneficiario", updatable = false, nullable = false)
    private Long idBeneficiario;

    @Column(name = "id_usuario", unique = true)
    private UUID idUsuario;

    @Column(name = "dni", nullable = false, unique = true, length = 8)
    private String dni;

    @Column(name = "nombres", nullable = false, length = 100)
    private String nombres;

    @Column(name = "apellidos", nullable = false, length = 100)
    private String apellidos;

    @Column(name = "telefono", length = 20)
    private String telefono;

    @Column(name = "correo", length = 150)
    private String correo;

    @Column(name = "direccion", length = 255)
    private String direccion;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn;

    public Beneficiario() {
    }

    public Beneficiario(Long idBeneficiario, UUID idUsuario, String dni, String nombres, String apellidos,
                        String telefono, String correo, String direccion, Instant creadoEn, Instant actualizadoEn) {
        this.idBeneficiario = idBeneficiario;
        this.idUsuario = idUsuario;
        this.dni = dni;
        this.nombres = nombres;
        this.apellidos = apellidos;
        this.telefono = telefono;
        this.correo = correo;
        this.direccion = direccion;
        this.creadoEn = creadoEn;
        this.actualizadoEn = actualizadoEn;
    }

    @PrePersist
    public void prePersist() {
        if (this.creadoEn == null) {
            this.creadoEn = Instant.now();
        }
        if (this.actualizadoEn == null) {
            this.actualizadoEn = Instant.now();
        }
    }

    @PreUpdate
    public void preUpdate() {
        this.actualizadoEn = Instant.now();
    }

    public Long getIdBeneficiario() { return idBeneficiario; }
    public void setIdBeneficiario(Long idBeneficiario) { this.idBeneficiario = idBeneficiario; }
    public UUID getIdUsuario() { return idUsuario; }
    public void setIdUsuario(UUID idUsuario) { this.idUsuario = idUsuario; }
    public String getDni() { return dni; }
    public void setDni(String dni) { this.dni = dni; }
    public String getNombres() { return nombres; }
    public void setNombres(String nombres) { this.nombres = nombres; }
    public String getApellidos() { return apellidos; }
    public void setApellidos(String apellidos) { this.apellidos = apellidos; }
    public String getTelefono() { return telefono; }
    public void setTelefono(String telefono) { this.telefono = telefono; }
    public String getCorreo() { return correo; }
    public void setCorreo(String correo) { this.correo = correo; }
    public String getDireccion() { return direccion; }
    public void setDireccion(String direccion) { this.direccion = direccion; }
    public Instant getCreadoEn() { return creadoEn; }
    public void setCreadoEn(Instant creadoEn) { this.creadoEn = creadoEn; }
    public Instant getActualizadoEn() { return actualizadoEn; }
    public void setActualizadoEn(Instant actualizadoEn) { this.actualizadoEn = actualizadoEn; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private Long idBeneficiario;
        private UUID idUsuario;
        private String dni;
        private String nombres;
        private String apellidos;
        private String telefono;
        private String correo;
        private String direccion;
        private Instant creadoEn;
        private Instant actualizadoEn;

        public Builder idBeneficiario(Long idBeneficiario) { this.idBeneficiario = idBeneficiario; return this; }
        public Builder idUsuario(UUID idUsuario) { this.idUsuario = idUsuario; return this; }
        public Builder dni(String dni) { this.dni = dni; return this; }
        public Builder nombres(String nombres) { this.nombres = nombres; return this; }
        public Builder apellidos(String apellidos) { this.apellidos = apellidos; return this; }
        public Builder telefono(String telefono) { this.telefono = telefono; return this; }
        public Builder correo(String correo) { this.correo = correo; return this; }
        public Builder direccion(String direccion) { this.direccion = direccion; return this; }
        public Builder creadoEn(Instant creadoEn) { this.creadoEn = creadoEn; return this; }
        public Builder actualizadoEn(Instant actualizadoEn) { this.actualizadoEn = actualizadoEn; return this; }

        public Beneficiario build() {
            return new Beneficiario(idBeneficiario, idUsuario, dni, nombres, apellidos, telefono, correo, direccion, creadoEn, actualizadoEn);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Beneficiario that = (Beneficiario) o;
        return Objects.equals(dni, that.dni);
    }

    @Override
    public int hashCode() {
        return Objects.hash(dni);
    }
}
