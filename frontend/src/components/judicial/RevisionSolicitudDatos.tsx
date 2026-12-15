import React, { useId } from 'react'
import type { EstadoCampoRevision, RevisionSolicitud } from '../../utils/revisionSolicitud'

const TITULOS: Record<RevisionSolicitud['tipo'], string> = {
  ALTA_DEPOSITO: 'Datos que se registrarán oficialmente al aprobar',
  MODIFICACION_DEPOSITO: 'Comparación de datos: valores actuales y propuestos',
  ANULACION_DEPOSITO: 'Depósito afectado por la solicitud de anulación',
}

const COLUMNA_PROPUESTA: Record<RevisionSolicitud['tipo'], string> = {
  ALTA_DEPOSITO: 'Valor propuesto',
  MODIFICACION_DEPOSITO: 'Valor propuesto',
  ANULACION_DEPOSITO: 'Situación del depósito',
}

const ETIQUETA_ESTADO: Record<EstadoCampoRevision, string> = {
  nuevo: 'Nuevo',
  cambia: 'Modificado',
  'sin-cambio': 'Sin cambios',
  'no-modificable': 'No modificable',
}

export interface RevisionSolicitudDatosProps {
  revision: RevisionSolicitud
}

/**
 * TASK-77G (P1-1): presenta los datos que el validador debe revisar antes de decidir.
 * En pantallas estrechas cada fila se apila mostrando su encabezado (atributo `data-label`).
 */
export const RevisionSolicitudDatos: React.FC<RevisionSolicitudDatosProps> = ({ revision }) => {
  const headingId = useId()
  const conActual = revision.tipo !== 'ALTA_DEPOSITO'
  const modificados = revision.filas.filter((f) => f.estado === 'cambia').length
  const columnaPropuesta = COLUMNA_PROPUESTA[revision.tipo]

  return (
    <section className="pj-revision" aria-labelledby={headingId} data-testid="revision-solicitud">
      <h4 id={headingId} className="pj-revision-titulo">
        {TITULOS[revision.tipo]}
      </h4>
      {revision.tipo === 'MODIFICACION_DEPOSITO' && revision.filas.length > 0 && (
        <p className="pj-revision-resumen" data-testid="revision-resumen">
          {modificados === 1 ? '1 campo modificado.' : `${modificados} campos modificados.`} Los campos sin cambios se
          muestran atenuados.
        </p>
      )}
      {revision.filas.length === 0 ? (
        <p className="pj-revision-resumen">No hay datos disponibles para revisar.</p>
      ) : (
        <table className="pj-revision-table">
          <thead>
            <tr>
              <th scope="col">Campo</th>
              {conActual && <th scope="col">Valor actual</th>}
              <th scope="col">{columnaPropuesta}</th>
            </tr>
          </thead>
          <tbody>
            {revision.filas.map((fila) => (
              <tr key={fila.campo} className={`pj-revision-fila-${fila.estado}`} data-campo={fila.campo}>
                <th scope="row">
                  {fila.etiqueta}
                  {fila.estado !== 'nuevo' && (
                    <span className={`pj-revision-marca pj-revision-marca-${fila.estado}`}>
                      {ETIQUETA_ESTADO[fila.estado]}
                    </span>
                  )}
                </th>
                {conActual && <td data-label="Valor actual">{fila.actual ?? '—'}</td>}
                <td data-label={columnaPropuesta}>{fila.propuesto}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  )
}
