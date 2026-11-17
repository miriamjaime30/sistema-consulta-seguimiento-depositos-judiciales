package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pruebas unitarias de especificación y mapeo JPA para las entidades de TASK-ID-05.
 * Valida nombres de tablas, columnas, restricciones, inmutabilidad de auditoría,
 * retención de refresh tokens y el diseño de asociación explícita (resolución de H-MAY-01, H-MAY-02, H-MEN-02, H-MEN-03).
 */
@DisplayName("Pruebas Unitarias de Mapeo JPA: Entidades del Dominio")
class JpaEntityMappingTest {

    @Test
    @DisplayName("Todas las entidades del dominio deben tener anotación @Entity y @Table con nombres canónicos")
    void entitiesHaveCorrectTableAnnotations() {
        assertThat(Usuario.class.getAnnotation(Entity.class)).isNotNull();
        assertThat(Usuario.class.getAnnotation(Table.class).name()).isEqualTo("usuario");

        assertThat(Rol.class.getAnnotation(Entity.class)).isNotNull();
        assertThat(Rol.class.getAnnotation(Table.class).name()).isEqualTo("rol");

        assertThat(Permiso.class.getAnnotation(Entity.class)).isNotNull();
        assertThat(Permiso.class.getAnnotation(Table.class).name()).isEqualTo("permiso");

        assertThat(UsuarioRol.class.getAnnotation(Entity.class)).isNotNull();
        assertThat(UsuarioRol.class.getAnnotation(Table.class).name()).isEqualTo("usuario_rol");

        assertThat(RolPermiso.class.getAnnotation(Entity.class)).isNotNull();
        assertThat(RolPermiso.class.getAnnotation(Table.class).name()).isEqualTo("rol_permiso");

        assertThat(RefreshToken.class.getAnnotation(Entity.class)).isNotNull();
        assertThat(RefreshToken.class.getAnnotation(Table.class).name()).isEqualTo("refresh_token");

        assertThat(AuditoriaIdentity.class.getAnnotation(Entity.class)).isNotNull();
        assertThat(AuditoriaIdentity.class.getAnnotation(Table.class).name()).isEqualTo("auditoria_identity");
    }

    @Test
    @DisplayName("Usuario debe mapear columnas canónicas y NO contener DNI, tipo_usuario ni contadores de bloqueo")
    void usuarioEntityConformsToSpecification() {
        List<String> fieldNames = Arrays.stream(Usuario.class.getDeclaredFields())
                .map(Field::getName)
                .collect(Collectors.toList());

        // Campos canónicos obligatorios
        assertThat(fieldNames).contains(
                "idUsuario", "nombres", "apellidos", "username",
                "correo", "passwordHash", "estado", "creadoEn", "actualizadoEn",
                "usuarioRoles", "refreshTokens"
        );

        // Restricciones negativas obligatorias
        assertThat(fieldNames).doesNotContain("dni");
        assertThat(fieldNames).doesNotContain("tipoUsuario");
        assertThat(fieldNames).doesNotContain("intentosFallidos");
        assertThat(fieldNames).doesNotContain("bloqueadoHasta");
        assertThat(fieldNames).doesNotContain("roles"); // Sin @ManyToMany directo (H-MAY-01)
    }

    @Test
    @DisplayName("Usuario.refreshTokens debe omitir orphanRemoval y excluir CascadeType.REMOVE (H-MAY-02)")
    void usuarioRefreshTokensCascadeConfiguration() throws Exception {
        Field refreshTokensField = Usuario.class.getDeclaredField("refreshTokens");
        OneToMany oneToMany = refreshTokensField.getAnnotation(OneToMany.class);
        assertThat(oneToMany).isNotNull();
        assertThat(oneToMany.orphanRemoval()).isFalse(); // Prohibido orphanRemoval

        List<CascadeType> cascades = Arrays.asList(oneToMany.cascade());
        assertThat(cascades).doesNotContain(CascadeType.ALL);
        assertThat(cascades).doesNotContain(CascadeType.REMOVE);
        assertThat(cascades).contains(CascadeType.PERSIST, CascadeType.MERGE);
    }

    @Test
    @DisplayName("RefreshToken debe mapear FK usuario y hash SHA-256 de 64 caracteres")
    void refreshTokenEntityConformsToSpecification() throws Exception {
        Field usuarioField = RefreshToken.class.getDeclaredField("usuario");
        assertThat(usuarioField.getAnnotation(ManyToOne.class)).isNotNull();
        JoinColumn joinColumn = usuarioField.getAnnotation(JoinColumn.class);
        assertThat(joinColumn).isNotNull();
        assertThat(joinColumn.name()).isEqualTo("id_usuario");
        assertThat(joinColumn.nullable()).isFalse();

        Field tokenHashField = RefreshToken.class.getDeclaredField("tokenHash");
        Column column = tokenHashField.getAnnotation(Column.class);
        assertThat(column).isNotNull();
        assertThat(column.name()).isEqualTo("token_hash");
        assertThat(column.unique()).isTrue();
        assertThat(column.length()).isEqualTo(64);
        assertThat(column.nullable()).isFalse();
    }

    @Test
    @DisplayName("AuditoriaIdentity no debe tener FK hacia Usuario (AC-01) y debe tener todas sus columnas updatable=false (H-MEN-02)")
    void auditoriaIdentityDoesNotHaveForeignKeyAndIsImmutable() throws Exception {
        Field idUsuarioOpField = AuditoriaIdentity.class.getDeclaredField("idUsuarioOperacion");
        assertThat(idUsuarioOpField.getAnnotation(ManyToOne.class)).isNull();
        assertThat(idUsuarioOpField.getType()).isEqualTo(java.util.UUID.class);

        // Columnas inmutables
        for (String fieldName : List.of("idUsuarioOperacion", "nombreUsuarioOperacion", "operacion",
                "entidad", "idEntidad", "detalles", "direccionIp", "fechaOperacion")) {
            Field field = AuditoriaIdentity.class.getDeclaredField(fieldName);
            Column col = field.getAnnotation(Column.class);
            assertThat(col).as("Columna " + fieldName + " debe tener @Column").isNotNull();
            assertThat(col.updatable()).as("Columna " + fieldName + " debe ser updatable=false").isFalse();
        }

        // Sin setters públicos que muten auditoría
        List<String> setterNames = Arrays.stream(AuditoriaIdentity.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()))
                .map(Method::getName)
                .filter(name -> name.startsWith("set") && !name.equals("setIdAuditoria"))
                .collect(Collectors.toList());
        assertThat(setterNames).as("AuditoriaIdentity no debe exponer setters públicos mutables").isEmpty();
    }

    @Test
    @DisplayName("Tablas intermedias: mapeo exclusivo por entidades de asociación sin @ManyToMany (H-MAY-01)")
    void associationEntitiesAreExplicitAndSingleWriters() throws Exception {
        // Usuario -> UsuarioRol
        Field urField = Usuario.class.getDeclaredField("usuarioRoles");
        assertThat(urField.getAnnotation(OneToMany.class)).isNotNull();
        assertThat(urField.getAnnotation(OneToMany.class).mappedBy()).isEqualTo("usuario");
        assertThat(Usuario.class.getDeclaredField("usuarioRoles").getAnnotation(ManyToMany.class)).isNull();

        // Rol -> UsuarioRol & RolPermiso
        Field rolUrField = Rol.class.getDeclaredField("usuarioRoles");
        assertThat(rolUrField.getAnnotation(OneToMany.class)).isNotNull();
        assertThat(rolUrField.getAnnotation(OneToMany.class).mappedBy()).isEqualTo("rol");

        Field rolRpField = Rol.class.getDeclaredField("rolPermisos");
        assertThat(rolRpField.getAnnotation(OneToMany.class)).isNotNull();
        assertThat(rolRpField.getAnnotation(OneToMany.class).mappedBy()).isEqualTo("rol");

        // Permiso -> RolPermiso
        Field permisoRpField = Permiso.class.getDeclaredField("rolPermisos");
        assertThat(permisoRpField.getAnnotation(OneToMany.class)).isNotNull();
        assertThat(permisoRpField.getAnnotation(OneToMany.class).mappedBy()).isEqualTo("permiso");

        // Claves compuestas en UsuarioRol y RolPermiso
        assertThat(UsuarioRol.class.getDeclaredField("id").getAnnotation(EmbeddedId.class)).isNotNull();
        assertThat(RolPermiso.class.getDeclaredField("id").getAnnotation(EmbeddedId.class)).isNotNull();
    }

    @Test
    @DisplayName("Equals y HashCode de AuditoriaIdentity: dos instancias transitorias no son iguales (H-MEN-03)")
    void auditoriaIdentityEqualsAndHashCode() throws Exception {
        AuditoriaIdentity a1 = new AuditoriaIdentity(java.util.UUID.randomUUID(), "usr1", "OP1", "ent", "id1", "{}", "127.0.0.1");
        AuditoriaIdentity a2 = new AuditoriaIdentity(java.util.UUID.randomUUID(), "usr2", "OP2", "ent", "id2", "{}", "127.0.0.1");

        // Dos transitorias distintas con idAuditoria == null NO deben ser iguales
        assertThat(a1).isNotEqualTo(a2);
        // Misma referencia transitoria debe ser igual
        assertThat(a1).isEqualTo(a1);

        // Estabilidad de hashCode
        int hashTransient = a1.hashCode();

        // Simular persistencia asignando idAuditoria mediante reflexión
        Field idField = AuditoriaIdentity.class.getDeclaredField("idAuditoria");
        idField.setAccessible(true);
        idField.set(a1, 100L);
        idField.set(a2, 100L);

        // Con mismo id persistido son iguales
        assertThat(a1).isEqualTo(a2);
        // El hashCode debe ser estable entre estado transitorio y persistido
        assertThat(a1.hashCode()).isEqualTo(hashTransient);

        // Con distinto id persistido no son iguales
        idField.set(a2, 200L);
        assertThat(a1).isNotEqualTo(a2);
    }

    @Test
    @DisplayName("Equals y HashCode de Usuario, Rol y Permiso deben basarse en claves naturales canónicas")
    void equalsAndHashCodeBasedOnBusinessKeys() {
        Usuario u1 = new Usuario("Juan", "Perez", "jperez", "jperez@example.test", "hash1");
        Usuario u2 = new Usuario("Juan Carlos", "Perez Gomez", "jperez", "otro@example.test", "hash2");
        assertThat(u1).isEqualTo(u2);
        assertThat(u1.hashCode()).isEqualTo(u2.hashCode());

        Rol r1 = new Rol("ADMINISTRADOR", "Desc 1");
        Rol r2 = new Rol("ADMINISTRADOR", "Desc 2");
        assertThat(r1).isEqualTo(r2);
        assertThat(r1.hashCode()).isEqualTo(r2.hashCode());

        Permiso p1 = new Permiso("USUARIO_CREAR", "Desc 1", "IDENTIDAD");
        Permiso p2 = new Permiso("USUARIO_CREAR", "Desc 2", "IDENTIDAD");
        assertThat(p1).isEqualTo(p2);
        assertThat(p1.hashCode()).isEqualTo(p2.hashCode());
    }
}
