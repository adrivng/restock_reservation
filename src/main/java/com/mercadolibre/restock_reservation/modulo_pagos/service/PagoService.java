package com.mercadolibre.restock_reservation.modulo_pagos.service;

import com.mercadolibre.restock_reservation.modulo_reservas.service.ReservaService;
import com.mercadolibre.restock_reservation.shared.event.EventoRestock;
import com.mercadolibre.restock_reservation.shared.model.EstadoPago;
import com.mercadolibre.restock_reservation.shared.model.EstadoReserva;
import com.mercadolibre.restock_reservation.shared.model.Pago;
import com.mercadolibre.restock_reservation.shared.model.Reserva;
import com.mercadolibre.restock_reservation.shared.model.TipoPago;
import com.mercadolibre.restock_reservation.shared.repository.PagoRepository;
import com.mercadolibre.restock_reservation.shared.repository.ReservaRepository;
import com.stripe.exception.CardException;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

/**
 * Orquesta el cobro y el reembolso contra Stripe.
 *
 * La llamada externa se hace FUERA de una transacción de base de datos.
 * La clave de idempotencia evita cobrar o reembolsar dos veces si se reintenta.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PagoService {

    private final ReservaRepository reservaRepository;
    private final PagoRepository pagoRepository;
    private final PagoTransaccionalService pagoTransaccionalService;
    private final ReservaService reservaService;
    private final StripeService stripeService;
    private final Clock clock;

    @Value("${pasarela.moneda:usd}")
    private String moneda;

    /**
     * Cobra una reserva PENDIENTE_PAGO.
     *
     * Si la clave de idempotencia ya fue usada, devuelve el pago existente
     * sin volver a llamar a Stripe.
     */
    public Pago procesarPago(Long reservaId, String claveIdempotencia) {
        return procesarPago(reservaId, claveIdempotencia, null);
    }

    /**
     * Cobra una reserva PENDIENTE_PAGO usando el medio de pago indicado.
     *
     * Si la clave de idempotencia ya fue usada, devuelve el pago existente
     * sin volver a llamar a Stripe.
     */
    public Pago procesarPago(Long reservaId, String claveIdempotencia, String tarjeta) {
        String clave = normalizarClave(claveIdempotencia);

        Optional<Pago> existente = pagoRepository.findByClaveIdempotencia(clave);
        if (existente.isPresent()) {
            log.info("Pago idempotente: la clave {} ya existe (estado {})",
                    clave, existente.get().getEstado());
            return validarPagoExistente(existente.get(), reservaId);
        }

        Reserva reserva = reservaRepository.findById(reservaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Reserva no encontrada"));

        if (reserva.getEstado() != EstadoReserva.PENDIENTE_PAGO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La reserva ya no está pendiente de pago: " + reserva.getEstado());
        }

        if (clock.instant().isAfter(reserva.getFechaLimitePago())) {
            reservaService.expirar(reservaId);
            throw new ResponseStatusException(HttpStatus.GONE,
                    "El tiempo para pagar la reserva venció");
        }

        Pago pago = pagoTransaccionalService.crearPendiente(
                Pago.cobro(reserva.getId(), reserva.getSubtotal(), clave));

        PaymentIntent intent;
        try {
            intent = stripeService.crearPago(
                    reserva.getId(),
                    reserva.getSubtotal(),
                    moneda,
                    clave,
                    tarjeta
            );
        } catch (CardException e) {
            pagoTransaccionalService.marcarFallido(pago.getId(),
                    "Pago rechazado: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED,
                    "El pago fue rechazado");
        } catch (StripeException e) {
            pagoTransaccionalService.marcarFallido(pago.getId(),
                    "Error de Stripe: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo contactar la pasarela de pago. Intente nuevamente.");
        }

        boolean aprobado = "succeeded".equals(intent.getStatus())
                || "requires_capture".equals(intent.getStatus());

        if (!aprobado) {
            pagoTransaccionalService.marcarFallido(pago.getId(),
                    "Stripe devolvió estado " + intent.getStatus());
            throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED,
                    "El pago fue rechazado");
        }

        return pagoTransaccionalService.confirmarPago(pago.getId(), intent.getId());
    }

    /**
     * Consume el evento de la SAGA y ejecuta el reembolso.
     *
     * Es idempotente: si ya está confirmado, no hace nada. Si quedó PENDIENTE
     * por un reintento, lo retoma. Si falla, la excepción hace que RabbitMQ
     * reintente y finalmente lo mande a la DLQ.
     */
    public void procesarReembolso(EventoRestock evento) {
        Optional<Pago> existente = pagoRepository.findByClaveIdempotencia(
                evento.getClaveIdempotencia());

        if (existente.isPresent() && existente.get().getEstado() == EstadoPago.CONFIRMADO) {
            log.info("Reembolso ya confirmado para la clave {}", evento.getClaveIdempotencia());
            return;
        }

        Pago cobro = pagoRepository
                .findFirstByReservaIdAndTipoAndEstadoOrderByFechaCreacionDesc(
                        evento.getReservaId(), TipoPago.COBRO, EstadoPago.CONFIRMADO)
                .orElse(null);

        if (cobro == null) {
            log.warn("No hay cobro confirmado para la reserva {}; no corresponde reembolsar",
                    evento.getReservaId());
            return;
        }

        Pago reembolso = existente.orElseGet(() -> pagoTransaccionalService.crearPendiente(
                Pago.reembolso(
                        evento.getReservaId(),
                        evento.getMonto(),
                        evento.getClaveIdempotencia()
                )
        ));

        Refund refund;
        try {
            refund = stripeService.reembolsar(
                    cobro.getTransaccionExternaId(),
                    evento.getMonto(),
                    evento.getClaveIdempotencia()
            );
        } catch (StripeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Error de Stripe al reembolsar: " + e.getMessage(), e);
        }

        if (!"succeeded".equals(refund.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Stripe devolvió estado " + refund.getStatus() + " para el reembolso");
        }

        pagoTransaccionalService.confirmarReembolso(reembolso.getId(), refund.getId());
        log.info("Reembolso confirmado para la reserva {} (monto {})",
                evento.getReservaId(), evento.getMonto());
    }

    private Pago validarPagoExistente(Pago pago, Long reservaId) {
        if (!pago.getReservaId().equals(reservaId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La clave de idempotencia ya fue usada para otra reserva");
        }
        if (pago.getEstado() == EstadoPago.PENDIENTE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El pago está en proceso");
        }
        return pago;
    }

    private String normalizarClave(String claveIdempotencia) {
        if (claveIdempotencia == null || claveIdempotencia.isBlank()) {
            return UUID.randomUUID().toString();
        }

        String clave = claveIdempotencia.trim();
        if (clave.length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La clave de idempotencia no puede superar los 255 caracteres");
        }
        return clave;
    }
}
