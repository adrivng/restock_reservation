package com.mercadolibre.restock_reservation.shared.event;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.mercadolibre.restock_reservation.shared.model.Pago;
import com.mercadolibre.restock_reservation.shared.model.Reserva;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Evento único del sistema. El campo {@code tipo} coincide con la routing key
 * y los campos opcionales se completan según el tipo de evento.
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(onlyExplicitlyIncluded = true)
@JsonPropertyOrder({
        "reservaId", "productoId", "usuarioId", "cantidad", "stockDisponible",
        "monto", "tipo", "fecha", "claveIdempotencia", "detalle", "eventoId"
})
public class EventoRestock {

    public static final String RESERVA_CREADA = "reserva.creada";
    public static final String PAGO_APROBADO = "pago.aprobado";
    public static final String PAGO_RECHAZADO = "pago.rechazado";
    public static final String STOCK_REPUESTO = "stock.repuesto";
    public static final String STOCK_LIBERADO = "stock.liberado";
    public static final String RESERVA_ASIGNADA = "reserva.asignada";
    public static final String RESERVA_EXPIRADA = "reserva.expirada";
    public static final String RESERVA_CANCELADA = "reserva.cancelada";
    public static final String PLAZO_ENTREGA_VENCIDO = "plazo.entrega.vencido";
    public static final String REEMBOLSO_SOLICITADO = "reembolso.solicitado";
    public static final String REEMBOLSO_CONFIRMADO = "reembolso.confirmado";

    private UUID eventoId;
    @ToString.Include
    private String tipo;
    private Instant fecha;
    @ToString.Include
    private Long reservaId;
    private Long usuarioId;
    @ToString.Include
    private Long productoId;
    @ToString.Include
    private Integer cantidad;
    private Integer stockDisponible;
    private BigDecimal monto;
    private String claveIdempotencia;
    private String detalle;

    private static EventoRestock base(String tipo) {
        EventoRestock evento = new EventoRestock();
        evento.eventoId = UUID.randomUUID();
        evento.tipo = tipo;
        evento.fecha = Instant.now();
        return evento;
    }

    public static EventoRestock reservaCreada(Reserva reserva) {
        EventoRestock evento = base(RESERVA_CREADA);
        evento.reservaId = reserva.getId();
        evento.usuarioId = reserva.getUsuarioId();
        evento.productoId = reserva.getProductoId();
        evento.cantidad = reserva.getCantidadSolicitada();
        return evento;
    }

    public static EventoRestock pagoAprobado(Reserva reserva, Pago pago) {
        EventoRestock evento = base(PAGO_APROBADO);
        evento.reservaId = reserva.getId();
        evento.usuarioId = reserva.getUsuarioId();
        evento.productoId = reserva.getProductoId();
        evento.cantidad = reserva.getCantidadSolicitada();
        evento.monto = pago.getMonto();
        return evento;
    }

    public static EventoRestock pagoRechazado(Long reservaId, String motivo) {
        EventoRestock evento = base(PAGO_RECHAZADO);
        evento.reservaId = reservaId;
        evento.detalle = motivo;
        return evento;
    }

    public static EventoRestock stockRepuesto(Long productoId, int cantidad, int stockDisponible) {
        EventoRestock evento = base(STOCK_REPUESTO);
        evento.productoId = productoId;
        evento.cantidad = cantidad;
        evento.stockDisponible = stockDisponible;
        return evento;
    }

    public static EventoRestock stockLiberado(Long productoId, int cantidad) {
        EventoRestock evento = base(STOCK_LIBERADO);
        evento.productoId = productoId;
        evento.cantidad = cantidad;
        return evento;
    }

    public static EventoRestock reservaAsignada(Reserva reserva, int cantidad) {
        EventoRestock evento = base(RESERVA_ASIGNADA);
        evento.reservaId = reserva.getId();
        evento.usuarioId = reserva.getUsuarioId();
        evento.productoId = reserva.getProductoId();
        evento.cantidad = cantidad;
        evento.detalle = "Se asignaron " + cantidad + " unidades";
        return evento;
    }

    public static EventoRestock reservaExpirada(Reserva reserva) {
        EventoRestock evento = base(RESERVA_EXPIRADA);
        evento.reservaId = reserva.getId();
        evento.usuarioId = reserva.getUsuarioId();
        evento.productoId = reserva.getProductoId();
        evento.detalle = reserva.getMotivoCancelacion();
        return evento;
    }

    public static EventoRestock reservaCancelada(Reserva reserva) {
        EventoRestock evento = base(RESERVA_CANCELADA);
        evento.reservaId = reserva.getId();
        evento.usuarioId = reserva.getUsuarioId();
        evento.productoId = reserva.getProductoId();
        evento.detalle = reserva.getMotivoCancelacion();
        return evento;
    }

    public static EventoRestock plazoEntregaVencido(Reserva reserva) {
        EventoRestock evento = base(PLAZO_ENTREGA_VENCIDO);
        evento.reservaId = reserva.getId();
        evento.usuarioId = reserva.getUsuarioId();
        evento.productoId = reserva.getProductoId();
        evento.cantidad = reserva.getCantidadPendiente();
        return evento;
    }

    public static EventoRestock reembolsoSolicitado(Reserva reserva, BigDecimal monto, String claveIdempotencia) {
        EventoRestock evento = base(REEMBOLSO_SOLICITADO);
        evento.reservaId = reserva.getId();
        evento.usuarioId = reserva.getUsuarioId();
        evento.productoId = reserva.getProductoId();
        evento.monto = monto;
        evento.claveIdempotencia = claveIdempotencia;
        return evento;
    }

    public static EventoRestock reembolsoConfirmado(Reserva reserva, Pago pago) {
        EventoRestock evento = base(REEMBOLSO_CONFIRMADO);
        evento.reservaId = reserva.getId();
        evento.usuarioId = reserva.getUsuarioId();
        evento.productoId = reserva.getProductoId();
        evento.monto = pago.getMonto();
        evento.detalle = pago.getTransaccionExternaId();
        return evento;
    }
}
