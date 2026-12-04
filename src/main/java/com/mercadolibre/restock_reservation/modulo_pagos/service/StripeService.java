package com.mercadolibre.restock_reservation.modulo_pagos.service;

import com.stripe.Stripe;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import com.stripe.param.RefundCreateParams;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * Envoltorio chico sobre el SDK de Stripe.
 * PagoService es el único que lo usa: el resto del sistema no conoce Stripe.
 */
@Service
public class StripeService {

    @Value("${stripe.api.key}")
    private String stripeApiKey;

    @PostConstruct
    public void init() {
        Stripe.apiKey = stripeApiKey;
    }

    public PaymentIntent crearPago(Long reservaId, BigDecimal monto,
                                   String moneda, String claveIdempotencia) throws StripeException {
        return crearPago(reservaId, monto, moneda, claveIdempotencia, null);
    }

    public PaymentIntent crearPago(Long reservaId, BigDecimal monto,
                                   String moneda, String claveIdempotencia,
                                   String tarjeta) throws StripeException {
        long montoEnCentavos = monto.multiply(BigDecimal.valueOf(100)).longValue();

        // Usa el PaymentMethod indicado (pm_...); si no es válido, cae en Visa 4242.
        String metodoPago = (tarjeta != null && !tarjeta.isBlank() && tarjeta.startsWith("pm_"))
                ? tarjeta
                : "pm_card_visa";

        PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
                .setAmount(montoEnCentavos)
                .setCurrency(moneda)
                .setDescription("Pago Reserva ID: " + reservaId)
                .setPaymentMethod(metodoPago)
                .setConfirm(true)
                .setAutomaticPaymentMethods(
                        PaymentIntentCreateParams.AutomaticPaymentMethods.builder()
                                .setEnabled(true)
                                .setAllowRedirects(
                                        PaymentIntentCreateParams.AutomaticPaymentMethods.AllowRedirects.NEVER)
                                .build())
                .build();

        // La misma clave de idempotencia evita cobrar dos veces si se reintenta.
        RequestOptions options = RequestOptions.builder()
                .setIdempotencyKey(claveIdempotencia)
                .build();

        return PaymentIntent.create(params, options);
    }

    public Refund reembolsar(String paymentIntentId, BigDecimal monto,
                             String claveIdempotencia) throws StripeException {
        long montoEnCentavos = monto.multiply(BigDecimal.valueOf(100)).longValue();

        RefundCreateParams params = RefundCreateParams.builder()
                .setPaymentIntent(paymentIntentId)
                .setAmount(montoEnCentavos)
                .build();

        RequestOptions options = RequestOptions.builder()
                .setIdempotencyKey(claveIdempotencia)
                .build();

        return Refund.create(params, options);
    }
}
