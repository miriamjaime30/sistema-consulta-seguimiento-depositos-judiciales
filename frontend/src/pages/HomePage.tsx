import React from 'react'
import { Link } from 'react-router-dom'
import { Landmark, ArrowRight, LogIn } from 'lucide-react'
import { useAuth } from '../context/AuthContext'

const PREGUNTAS_FRECUENTES: ReadonlyArray<{ pregunta: string; respuesta: string }> = [
  {
    pregunta: '¿Cómo consulto mis depósitos judiciales?',
    respuesta:
      'Inicie sesión con su usuario o correo electrónico y su contraseña. En «Mis Depósitos» verá los depósitos de los expedientes en los que está registrado como beneficiario, con su estado actual.',
  },
  {
    pregunta: '¿Cómo hago el seguimiento de un expediente?',
    respuesta:
      'En «Mis Expedientes» encontrará los expedientes en los que participa. Desde cada uno puede revisar sus datos y los depósitos relacionados.',
  },
  {
    pregunta: '¿Qué información puedo consultar?',
    respuesta:
      'El número y el estado de cada depósito, su monto, el órgano jurisdiccional, el historial de cambios de estado y los datos generales del expediente.',
  },
  {
    pregunta: '¿Cómo reviso o descargo los documentos disponibles?',
    respuesta:
      'En el detalle de cada depósito puede descargar un reporte en PDF. Es un documento informativo: no constituye un certificado judicial ni una autorización de cobro.',
  },
  {
    pregunta: '¿Qué hago si no encuentro mi información?',
    respuesta:
      'Puede ser que su vinculación con el expediente aún no esté registrada o haya vencido. Acérquese al despacho judicial que tramita su expediente con su documento de identidad.',
  },
]

/* ---------------------------------------------------------------------------------------------
 * Iconografía propia de la portada (SVG de trazo, 24 × 24). Decorativa: siempre con aria-hidden.
 * ------------------------------------------------------------------------------------------- */
type NombreIcono =
  | 'deposito'
  | 'montoOrgano'
  | 'historial'
  | 'pdf'
  | 'sesion'
  | 'perfil'
  | 'sinPagos'
  | 'portal'
  | 'consulta'
  | 'despacho'
  | 'metricas'

const TRAZOS_ICONO: Record<NombreIcono, React.ReactNode> = {
  deposito: (
    <>
      <rect x="3" y="6" width="18" height="12" rx="2" />
      <circle cx="12" cy="12" r="2.6" />
      <path d="M6.5 9.5v5M17.5 9.5v5" />
    </>
  ),
  montoOrgano: (
    <>
      <path d="M12 4v15M7.5 19.5h9M5 7h14" />
      <path d="M5 7 2.5 12.5M5 7l2.5 5.5M2.5 12.5h5a2.5 2.5 0 0 1-5 0z" />
      <path d="M19 7l-2.5 5.5M19 7l2.5 5.5M16.5 12.5h5a2.5 2.5 0 0 1-5 0z" />
    </>
  ),
  historial: (
    <>
      <path d="M3.5 12a8.5 8.5 0 1 0 2.5-6" />
      <path d="M3 4v3.5h3.5" />
      <path d="M12 7.5V12l3 2" />
    </>
  ),
  pdf: (
    <>
      <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z" />
      <path d="M14 3v5h5" />
      <path d="M8.5 13h7M8.5 16.5h5" />
    </>
  ),
  sesion: (
    <>
      <rect x="5" y="10.5" width="14" height="9.5" rx="2" />
      <path d="M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5" />
      <path d="M12 14.5v2" />
    </>
  ),
  perfil: (
    <>
      <circle cx="10" cy="8" r="3.5" />
      <path d="M3.5 19.5a6.5 6.5 0 0 1 11-4.6" />
      <path d="m15.5 17.5 2 2 3.5-4" />
    </>
  ),
  sinPagos: (
    <>
      <rect x="3" y="6" width="18" height="12" rx="2" />
      <path d="M3 10h18" />
      <path d="m4 4 16 16" />
    </>
  ),
  portal: (
    <>
      <path d="M3.5 7.5a2 2 0 0 1 2-2h3.8l2 2h7.2a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z" />
      <path d="M8 13h8" />
    </>
  ),
  consulta: (
    <>
      <circle cx="10.5" cy="10.5" r="6" />
      <path d="m15 15 5.5 5.5" />
      <path d="M8 10.5h5" />
    </>
  ),
  despacho: (
    <>
      <path d="M3 20h18M4.5 9.5 12 4l7.5 5.5M5.5 9.5h13" />
      <path d="M7 12v5.5M12 12v5.5M17 12v5.5" />
    </>
  ),
  metricas: (
    <>
      <path d="M4 20h16" />
      <path d="M7 16.5v-5M12 16.5V7M17 16.5v-8" />
    </>
  ),
}

const Icono: React.FC<{ nombre: NombreIcono }> = ({ nombre }) => (
  <svg
    viewBox="0 0 24 24"
    width="24"
    height="24"
    fill="none"
    stroke="currentColor"
    strokeWidth={1.6}
    strokeLinecap="round"
    strokeLinejoin="round"
    aria-hidden="true"
    focusable="false"
  >
    {TRAZOS_ICONO[nombre]}
  </svg>
)

/** Recorrido del beneficiario. Solo describe lo que el sistema hace hoy. */
const PASOS: ReadonlyArray<{ numero: string; titulo: string; texto: string }> = [
  {
    numero: 'I',
    titulo: 'Registro de la vinculación',
    texto: 'El personal judicial autorizado registra su vinculación como beneficiario del expediente.',
  },
  {
    numero: 'II',
    titulo: 'Inicio de sesión',
    texto: 'Ingresa con su usuario o correo electrónico y su contraseña.',
  },
  {
    numero: 'III',
    titulo: 'Consulta y seguimiento',
    texto: 'Revisa el estado de sus depósitos, su historial y los datos generales del expediente.',
  },
]

/** Información disponible para el beneficiario, tal como la describen las preguntas frecuentes. */
const CONSULTAS: ReadonlyArray<{ icono: NombreIcono; titulo: string; texto: string }> = [
  { icono: 'deposito', titulo: 'Estado de cada depósito', texto: 'El número del depósito y su estado actual.' },
  {
    icono: 'montoOrgano',
    titulo: 'Monto y órgano jurisdiccional',
    texto: 'El monto depositado y el órgano que tramita el expediente.',
  },
  { icono: 'historial', titulo: 'Historial de estados', texto: 'Los cambios de estado del depósito, en orden cronológico.' },
  {
    icono: 'pdf',
    titulo: 'Reporte en PDF',
    texto: 'Un documento informativo descargable. No es un certificado judicial ni autoriza cobros.',
  },
]

/** Características respaldadas por el funcionamiento actual del sistema. */
const GARANTIAS: ReadonlyArray<{ icono: NombreIcono; titulo: string; texto: string }> = [
  {
    icono: 'sesion',
    titulo: 'Acceso con sesión',
    texto: 'Los expedientes y depósitos solo se consultan después de iniciar sesión.',
  },
  {
    icono: 'perfil',
    titulo: 'Acceso según su perfil',
    texto: 'Lo que cada cuenta puede consultar depende de su perfil y de los permisos que tiene asignados.',
  },
  { icono: 'sinPagos', titulo: 'Sin pagos en línea', texto: 'Esta plataforma no procesa pagos ni cobros en línea.' },
]

export const HomePage: React.FC = () => {
  const { isAuthenticated, hasRole, hasAuthority, hasAnyAuthority } = useAuth()

  const canConsultReports = isAuthenticated && hasAuthority('REPORTE_CONSULTAR')
  const isJudicialStaff =
    isAuthenticated &&
    (hasRole('PERSONAL_JUDICIAL') || hasRole('PERSONAL_VALIDADOR')) &&
    hasAnyAuthority([
      'EXPEDIENTE_CONSULTAR',
      'DEPOSITO_REGISTRAR',
      'DEPOSITO_VALIDAR',
      'ASOCIACION_CONSULTAR',
      'ASOCIACION_REVOCAR_SOLICITAR',
      'ASOCIACION_REVOCAR_VALIDAR',
    ])
  const isAdmin = isAuthenticated && hasRole('ADMINISTRADOR')
  const isBeneficiary = isAuthenticated && hasRole('BENEFICIARIO')
  const tieneAccesos = isBeneficiary || canConsultReports || isJudicialStaff || isAdmin

  return (
    // `.pj-bleed` activa el ancho completo del marco inmersivo de MainLayout (etapa 2).
    <div className="pj-bleed pj-home">
      {/* Presentación institucional */}
      <section className="pj-home-hero" aria-labelledby="home-titulo">
        <div className="pj-home-hero__inner">
          <div className="pj-home-hero__content">
            <div className="pj-home-hero__eyebrow">
              <Landmark size={14} aria-hidden="true" />
              <span>Corte Superior de Justicia de Ayacucho</span>
            </div>

            <h1 id="home-titulo" className="pj-home-hero__title">
              Sistema de Consulta y Seguimiento de <span className="pj-home-hero__accent">Depósitos Judiciales</span>
            </h1>

            <p className="pj-home-hero__lead">
              Consulte el estado de sus depósitos judiciales y el seguimiento de los expedientes en los que participa, en el
              Distrito Judicial de Ayacucho.
            </p>

            {!isAuthenticated && (
              <div className="pj-home-hero__actions">
                <Link to="/login" className="pj-btn pj-btn-primary pj-home-hero__cta">
                  <LogIn size={16} aria-hidden="true" />
                  <span>Iniciar sesión</span>
                </Link>
                <Link to="/recuperar-contrasena" className="pj-btn pj-btn-outline pj-home-hero__secondary">
                  <span>¿Olvidaste tu contraseña?</span>
                </Link>
              </div>
            )}
          </div>

          <div className="pj-home-hero__visual" aria-hidden="true">
            <div className="pj-home-hero__figure">
              {/* Ilustración arquitectónica original (vectorial y abstracta; no representa ninguna sede real),
                  servida como recurso estático. Decorativa: el contenedor ya tiene aria-hidden. */}
              <img
                src="/assets/ilustracion-arquitectonica-portada.svg"
                alt=""
                width={560}
                height={440}
                className="pj-home-illustration"
              />
            </div>
            <div className="pj-home-seal">
              <img src="/assets/logo-pj.png" alt="" className="pj-home-seal__logo" />
            </div>
          </div>
        </div>
      </section>

      <div className="container pj-home-body">
        {/* Accesos de la cuenta autenticada: mismas condiciones, textos y destinos que antes */}
        {tieneAccesos && (
          <section className="pj-home-section" aria-labelledby="home-accesos-heading">
            <div className="pj-home-section__header">
              <h2 id="home-accesos-heading" className="pj-home-section__title">
                Sus accesos
              </h2>
            </div>
            <div className="pj-home-grid pj-home-grid--access">
              {isBeneficiary && (
                <div className="pj-access-card pj-home-access">
                  <span className="pj-home-niche" aria-hidden="true">
                    <Icono nombre="portal" />
                  </span>
                  <div className="pj-home-access__body">
                    <div className="pj-access-card__title">Portal del beneficiario</div>
                    <p className="pj-access-card__text">
                      Revise los expedientes en los que está registrado como beneficiario y el estado de sus depósitos.
                    </p>
                    <Link to="/portal" className="pj-btn pj-btn-primary pj-btn-sm pj-home-access__link">
                      <span>Ir a Mi Portal del Beneficiario</span>
                      <ArrowRight size={15} aria-hidden="true" />
                    </Link>
                  </div>
                </div>
              )}
              {canConsultReports && (
                <div className="pj-access-card pj-home-access">
                  <span className="pj-home-niche" aria-hidden="true">
                    <Icono nombre="consulta" />
                  </span>
                  <div className="pj-home-access__body">
                    <div className="pj-access-card__title">Consulta de expedientes</div>
                    <p className="pj-access-card__text">Consulte los datos y el historial de un expediente judicial.</p>
                    <Link to="/seguimiento" className="pj-btn pj-btn-primary pj-btn-sm pj-home-access__link">
                      <span>Consultar expedientes</span>
                      <ArrowRight size={15} aria-hidden="true" />
                    </Link>
                  </div>
                </div>
              )}
              {isJudicialStaff && (
                <div className="pj-access-card pj-home-access">
                  <span className="pj-home-niche" aria-hidden="true">
                    <Icono nombre="despacho" />
                  </span>
                  <div className="pj-home-access__body">
                    <div className="pj-access-card__title">Despacho judicial</div>
                    <p className="pj-access-card__text">
                      Gestione expedientes, depósitos, beneficiarios y solicitudes según los permisos de su cuenta.
                    </p>
                    <Link to="/judicial" className="pj-btn pj-btn-outline pj-btn-sm pj-home-access__link">
                      <span>Ir al Área Judicial</span>
                      <ArrowRight size={15} aria-hidden="true" />
                    </Link>
                  </div>
                </div>
              )}
              {isAdmin && (
                <div className="pj-access-card pj-home-access">
                  <span className="pj-home-niche" aria-hidden="true">
                    <Icono nombre="metricas" />
                  </span>
                  <div className="pj-home-access__body">
                    <div className="pj-access-card__title">Administración del sistema</div>
                    <p className="pj-access-card__text">
                      Consulte las métricas de diagnóstico disponibles del módulo de reportes.
                    </p>
                    <Link to="/admin" className="pj-btn pj-btn-outline pj-btn-sm pj-home-access__link">
                      <span>Ir a Administración</span>
                      <ArrowRight size={15} aria-hidden="true" />
                    </Link>
                  </div>
                </div>
              )}
            </div>
          </section>
        )}

        {/* Presentación del servicio para visitantes sin sesión */}
        {!isAuthenticated && (
          <>
            <section className="pj-home-section" aria-labelledby="home-pasos-heading">
              <div className="pj-home-section__header">
                <h2 id="home-pasos-heading" className="pj-home-section__title">
                  Cómo funciona
                </h2>
                <p className="pj-home-section__intro">
                  El sistema permite a los beneficiarios consultar en línea el estado de sus depósitos judiciales y de los
                  expedientes en los que participan.
                </p>
              </div>
              <ol className="pj-home-timeline">
                {PASOS.map((paso) => (
                  <li key={paso.numero} className="pj-home-timeline__item">
                    <span className="pj-home-timeline__number" aria-hidden="true">
                      {paso.numero}
                    </span>
                    <div className="pj-home-timeline__body">
                      <h3 className="pj-home-timeline__title">{paso.titulo}</h3>
                      <p className="pj-home-timeline__text">{paso.texto}</p>
                    </div>
                  </li>
                ))}
              </ol>
            </section>

            <section className="pj-home-section" aria-labelledby="home-consultas-heading">
              <div className="pj-home-section__header">
                <h2 id="home-consultas-heading" className="pj-home-section__title">
                  Qué puede consultar
                </h2>
                <p className="pj-home-section__intro">
                  Como beneficiario con una vinculación vigente, en cada expediente puede revisar:
                </p>
              </div>
              <ul className="pj-home-grid pj-home-grid--features">
                {CONSULTAS.map((item) => (
                  <li key={item.titulo} className="pj-home-feature">
                    <span className="pj-home-niche" aria-hidden="true">
                      <Icono nombre={item.icono} />
                    </span>
                    <h3 className="pj-home-feature__title">{item.titulo}</h3>
                    <p className="pj-home-feature__text">{item.texto}</p>
                  </li>
                ))}
              </ul>
            </section>

            <section className="pj-home-section pj-home-guarantees" aria-labelledby="home-garantias-heading">
              <div className="pj-home-guarantees__aside">
                <span className="pj-home-guarantees__emblem" aria-hidden="true">
                  <Icono nombre="despacho" />
                </span>
                <h2 id="home-garantias-heading" className="pj-home-section__title">
                  Protección de sus datos
                </h2>
              </div>
              <ul className="pj-home-grid pj-home-grid--guarantees">
                {GARANTIAS.map((item) => (
                  <li key={item.titulo} className="pj-home-guarantee">
                    <span className="pj-home-guarantee__icon" aria-hidden="true">
                      <Icono nombre={item.icono} />
                    </span>
                    <div>
                      <h3 className="pj-home-guarantee__title">{item.titulo}</h3>
                      <p className="pj-home-guarantee__text">{item.texto}</p>
                    </div>
                  </li>
                ))}
              </ul>
            </section>
          </>
        )}

        {/* Preguntas frecuentes sobre el uso del sistema */}
        <section className="pj-home-section pj-home-faq-section" aria-labelledby="home-faq-heading">
          <div className="pj-home-section__header">
            <h2 id="home-faq-heading" className="pj-home-section__title">
              Preguntas frecuentes
            </h2>
            <p className="pj-home-section__intro">
              Respuestas a las consultas más habituales sobre el acceso y el uso del sistema.
            </p>
          </div>

          <div className="pj-home-faq">
            {PREGUNTAS_FRECUENTES.map((item) => (
              <details key={item.pregunta} className="pj-home-faq__item">
                <summary className="pj-home-faq__question">{item.pregunta}</summary>
                <p className="pj-home-faq__answer">{item.respuesta}</p>
              </details>
            ))}
          </div>
        </section>
      </div>
    </div>
  )
}
