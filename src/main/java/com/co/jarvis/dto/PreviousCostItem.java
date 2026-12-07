package com.co.jarvis.dto;

import java.io.Serializable;

/**
 * Comparación del costo de un ítem de una factura contra la COMPRA ANTERIOR
 * (la última compra de la misma presentación registrada antes de esa factura).
 * Si no hay compra anterior, los campos previous* vienen nulos (primera compra).
 */
public record PreviousCostItem(
    String barcode,
    /** Costo total/u (costo + IVA/u + flete/u) del ítem en la factura consultada */
    double currentUnitTotalCost,
    Double previousUnitCost,
    Double previousVatPerUnit,
    Double previousFreightPerUnit,
    Double previousUnitTotalCost,
    Double previousQuantity,
    String previousInvoiceId,
    String previousInvoiceNumber,
    String previousInvoiceDate,
    String previousSupplierId,
    String previousSupplierName
) implements Serializable {}
