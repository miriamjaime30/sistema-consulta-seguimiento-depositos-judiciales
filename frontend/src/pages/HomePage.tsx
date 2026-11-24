import React from 'react'
import { useNavigate, Link } from 'react-router-dom'
import { Landmark, Search, ShieldCheck, Clock, FileCheck, ArrowRight, HelpCircle } from 'lucide-react'
import { ExpedienteSearch } from '../components/judicial/ExpedienteSearch'
import { Button } from '../components/common/Button'

export const HomePage: React.FC = () => {
  const navigate = useNavigate()

  const handleSearch = (expedienteId: number) => {
    navigate(`/seguimiento?expedienteId=${expedienteId}`)
  }

  return (
    <div>
      {/* Sección Hero Editorial Institucional */}
      <section
        style={{
          borderBottom: '1px solid var(--pj-border)',
          paddingBottom: '2.5rem',
          marginBottom: '2.5rem',
        }}
      >
        <div style={{ maxWidth: '820px' }}>
          <div
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              gap: '0.4rem',
              backgroundColor: 'var(--pj-sand)',
              padding: '0.25rem 0.65rem',
              borderRadius: 'var(--radius-xs)',
              fontSize: '0.8rem',
              fontWeight: 600,
              color: 'var(--pj-slate)',
              marginBottom: '1rem',
            }}
          >
            <Landmark size={14} style={{ color: 'var(--pj-crimson)' }} />
            <span>Corte Superior de Justicia de Ayacucho • Transparencia Jurisdiccional</span>
          </div>

          <h1 style={{ fontSize: '2.4rem', marginBottom: '1rem', color: 'var(--pj-slate-dark)' }}>
            Consulta y Seguimiento de Depósitos Judiciales
          </h1>

          <p style={{ fontSize: '1.1rem', lineHeight: 1.6, color: 'var(--pj-slate-light)', marginBottom: '2rem' }}>
            Plataforma pública para la verificación trazable del estado procesal y los movimientos de consignaciones judiciales en el Distrito Judicial de Ayacucho.
          </p>

          {/* Buscador Prominente */}
          <div className="pj-card" style={{ backgroundColor: 'var(--pj-paper)', border: '1px solid var(--pj-border-strong)' }}>
            <ExpedienteSearch onSearch={handleSearch} />
          </div>
        </div>
      </section>

      {/* Guía en 3 Pasos para el Ciudadano / Beneficiario */}
      <section style={{ marginBottom: '3rem' }}>
        <h2 style={{ fontSize: '1.35rem', marginBottom: '1.5rem', color: 'var(--pj-slate-dark)' }}>
          ¿Cómo realizar el seguimiento de su causa judicial?
        </h2>

        <div
          style={{
            display: 'grid',
            gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))',
            gap: '1.5rem',
          }}
        >
          {/* Paso 1 */}
          <div className="pj-card" style={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
            <div
              style={{
                width: '40px',
                height: '40px',
                borderRadius: 'var(--radius-sm)',
                backgroundColor: 'var(--pj-sand)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: 'var(--pj-crimson)',
                fontWeight: 700,
                fontSize: '1.1rem',
                marginBottom: '1rem',
              }}
            >
              1
            </div>
            <h3 style={{ fontSize: '1.1rem', marginBottom: '0.5rem' }}>Identifique su Expediente</h3>
            <p style={{ fontSize: '0.875rem', lineHeight: 1.5, color: 'var(--pj-slate-light)', flex: 1 }}>
              Obtenga el código numérico o estándar de su causa (ejemplo: <code>120501</code> o <code>00123-2024-0-0501-JR-CI-01</code>) provisto en su cédula de notificación.
            </p>
          </div>

          {/* Paso 2 */}
          <div className="pj-card" style={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
            <div
              style={{
                width: '40px',
                height: '40px',
                borderRadius: 'var(--radius-sm)',
                backgroundColor: 'var(--pj-sand)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: 'var(--pj-crimson)',
                fontWeight: 700,
                fontSize: '1.1rem',
                marginBottom: '1rem',
              }}
            >
              2
            </div>
            <h3 style={{ fontSize: '1.1rem', marginBottom: '0.5rem' }}>Verifique la Integridad Causal</h3>
            <p style={{ fontSize: '0.875rem', lineHeight: 1.5, color: 'var(--pj-slate-light)', flex: 1 }}>
              Consulte la línea de tiempo cronológica de versiones. Cada actualización procesal cuenta con garantías criptográficas de inmutabilidad y orden estricto.
            </p>
          </div>

          {/* Paso 3 */}
          <div className="pj-card" style={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
            <div
              style={{
                width: '40px',
                height: '40px',
                borderRadius: 'var(--radius-sm)',
                backgroundColor: 'var(--pj-sand)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                color: 'var(--pj-crimson)',
                fontWeight: 700,
                fontSize: '1.1rem',
                marginBottom: '1rem',
              }}
            >
              3
            </div>
            <h3 style={{ fontSize: '1.1rem', marginBottom: '0.5rem' }}>Consulte Depósitos Asociados</h3>
            <p style={{ fontSize: '0.875rem', lineHeight: 1.5, color: 'var(--pj-slate-light)', flex: 1 }}>
              Revise las órdenes de consignación y estado de endoso emitidas por el Juzgado Especializado correspondiente.
            </p>
          </div>
        </div>
      </section>

      {/* Acceso Rápido a Casos de Demostración Sembrados */}
      <section
        style={{
          backgroundColor: 'var(--pj-sand-light)',
          border: '1px solid var(--pj-border)',
          borderRadius: 'var(--radius-md)',
          padding: '1.75rem 2rem',
        }}
      >
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '1rem' }}>
          <div>
            <h3 style={{ fontSize: '1.15rem', color: 'var(--pj-slate-dark)' }}>
              ¿Desea explorar un expediente de prueba?
            </h3>
            <p style={{ fontSize: '0.875rem', color: 'var(--pj-slate-light)', marginTop: '0.25rem' }}>
              Consulte el expediente de prueba <code>#120501</code> precargado en las bases de datos de la Corte Superior de Ayacucho.
            </p>
          </div>

          <Button
            variant="outline"
            onClick={() => handleSearch(120501)}
            icon={<ArrowRight size={16} />}
          >
            Ver Expediente #120501
          </Button>
        </div>
      </section>
    </div>
  )
}
