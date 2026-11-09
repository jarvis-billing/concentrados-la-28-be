// MongoDB Shell (mongosh) — Corte para iniciar la vinculación pago ↔ factura de compra
//
// Deja como PAGADAS las facturas de compra registradas antes del corte que hoy
// aparecen PENDIENTE o PARCIAL, y cierra los anticipos de proveedor que siguen
// abiertos. Desde el corte en adelante, los pagos se relacionan con las facturas
// desde la pantalla de pagos y al guardar la compra.
//
// Uso:
//   mongosh "<cadena de conexión>/concent_la_28_prod" scripts/cierre-pagos-proveedor-inicio-vinculacion.js
//
// 1. Ejecutar con DRY_RUN = true y revisar el listado.
// 2. Cambiar DRY_RUN = false y ejecutar de nuevo para aplicar.
// 3. Para deshacer: MODE = "ROLLBACK" (usa los valores guardados en legacy_prev_*).

// 📝 CONFIGURA AQUÍ ---------------------------------------------------------
const MODE = "APPLY";                 // "APPLY" | "ROLLBACK"
const DRY_RUN = false;                 // true = solo muestra lo que haría
const CUTOFF = new Date();            // registros creados antes de esta fecha. Ej: new Date("2026-11-09T05:00:00Z") = 9 nov 00:00 Colombia
const CLOSE_OPEN_ADVANCES = true;     // false = conservar los anticipos abiertos para aplicarlos a facturas nuevas

// Proveedor que se vincula manualmente: se dejan abiertos sus últimos pagos sin aplicar
// y las facturas indicadas, para relacionarlos desde la pantalla de pagos.
const KEEP_OPEN = {
    nit: "901804484",                 // AGRODISTRIBUCIONES LA MEJOR HL SAS — NIT 901804484-0 (sin dígito de verificación)
    payments: 5,                      // últimos pagos registrados sin aplicar que quedan abiertos
    invoiceNumbers: [                 // facturas de este proveedor que siguen pendientes (número exacto, con espacios)
        "HLF45093",                   // 2026-10-30 · $24.962.582
        "HLF 44990"                   // 2026-11-02 · $1.023.740
    ]
};
// ---------------------------------------------------------------------------

const ZERO = NumberDecimal("0");
const toDec = (expr) => ({ $convert: { input: expr, to: "decimal", onError: ZERO, onNull: ZERO } });
const fmt = (v) => {
    const n = Number(v && v.toString ? v.toString() : v) || 0;
    return "$" + n.toLocaleString("es-CO", { maximumFractionDigits: 0 });
};

// Proveedor excluido parcialmente (se resuelve por NIT, con o sin dígito de verificación)
const keepOpenPaymentIds = [];
const keepOpenInvoiceIds = [];
if (MODE === "APPLY" && KEEP_OPEN && KEEP_OPEN.nit) {
    const suppliers = db.SUPPLIERS.find({ idNumber: { $regex: "^" + KEEP_OPEN.nit } }).toArray();
    if (suppliers.length !== 1) {
        throw new Error("Se esperaba 1 proveedor con NIT " + KEEP_OPEN.nit + " y se encontraron " + suppliers.length +
                        ". Revisa KEEP_OPEN.nit antes de continuar.");
    }
    const supplier = suppliers[0];
    const sid = supplier._id.toString().replace(/^ObjectId\("(.*)"\)$/, "$1");
    const sidValues = [sid];
    try { sidValues.push(ObjectId(sid)); } catch (e) { /* id no es ObjectId */ }

    db.SUPPLIER_PAYMENTS.find({ supplierId: { $in: sidValues }, status: { $in: ["ADELANTO", "PARCIAL"] } })
        .sort({ createdAt: -1, paymentDate: -1 }).limit(KEEP_OPEN.payments)
        .forEach(function (p) { keepOpenPaymentIds.push(p._id); });

    const wanted = KEEP_OPEN.invoiceNumbers || [];
    if (wanted.length > 0) {
        const found = db.PURCHASE_INVOICES.find({
            $and: [
                { $or: [{ "supplier._id": { $in: sidValues } }, { "supplier.id": { $in: sidValues } }] },
                { $or: [{ invoice_number: { $in: wanted } }, { invoiceNumber: { $in: wanted } }] },
                { status: { $ne: "CANCELLED" } }
            ]
        }).toArray();
        const foundNumbers = found.map(function (i) { return i.invoice_number || i.invoiceNumber; });
        const missing = wanted.filter(function (n) { return foundNumbers.indexOf(n) < 0; });
        if (missing.length > 0 || found.length !== wanted.length) {
            throw new Error("Facturas a dejar pendientes: se esperaban " + wanted.length + " y se encontraron " + found.length +
                            (missing.length ? " (no encontradas: " + missing.join(", ") + ")" : "") +
                            ". Revisa KEEP_OPEN.invoiceNumbers antes de continuar.");
        }
        found.forEach(function (i) { keepOpenInvoiceIds.push(i._id); });
    }
    print("Proveedor que queda abierto: " + supplier.name + " (" + supplier.idNumber + ") — " +
          keepOpenPaymentIds.length + " pago(s) y " + keepOpenInvoiceIds.length + " factura(s) sin cerrar");
}

// Facturas: los documentos antiguos pueden tener los campos en camelCase
const invoiceFilter = {
    $and: [
        { _id: { $nin: keepOpenInvoiceIds } },
        { $expr: { $lt: [{ $ifNull: ["$created_at", "$createdAt", new Date(0)] }, CUTOFF] } },
        { status: { $ne: "CANCELLED" } },
        { legacy_closed_at: { $exists: false } },
        { $or: [
            { payment_status: { $in: ["PENDIENTE", "PARCIAL"] } },
            { payment_status: { $exists: false } },
            { payment_status: null }
        ] }
    ]
};

const advanceFilter = {
    $and: [
        { _id: { $nin: keepOpenPaymentIds } },
        { $expr: { $lt: [{ $ifNull: ["$createdAt", "$paymentDate", new Date(0)] }, CUTOFF] } },
        { status: { $in: ["ADELANTO", "PARCIAL"] } },
        { legacyClosed: { $ne: true } }
    ]
};

if (MODE === "APPLY") {
    print("=== Corte de pagos a proveedor: " + CUTOFF.toISOString() + (DRY_RUN ? " (SIMULACIÓN)" : "") + " ===");

    // 1. Facturas que quedarán pagadas
    const invoices = db.PURCHASE_INVOICES.aggregate([
        { $match: invoiceFilter },
        { $project: {
            number: { $ifNull: ["$invoice_number", "$invoiceNumber"] },
            supplier: "$supplier.name",
            status: { $ifNull: ["$payment_status", "SIN ESTADO"] },
            total: toDec({ $ifNull: ["$total_amount", "$totalAmount"] }),
            paid: toDec("$total_paid")
        } },
        { $sort: { supplier: 1, number: 1 } }
    ]).toArray();

    let balanceSum = 0;
    print("\nFacturas a marcar como PAGADO: " + invoices.length);
    invoices.forEach(function (inv) {
        const balance = Number(inv.total.toString()) - Number(inv.paid.toString());
        balanceSum += balance;
        print("  " + (inv.supplier || "?") + " | Fact. " + (inv.number || inv._id) + " | " + inv.status +
              " | total " + fmt(inv.total) + " | pagado " + fmt(inv.paid) + " | saldo " + fmt(balance));
    });
    print("Saldo total que se da por pagado: " + fmt(balanceSum));

    // 2. Anticipos abiertos
    const advances = CLOSE_OPEN_ADVANCES ? db.SUPPLIER_PAYMENTS.find(advanceFilter).sort({ supplierName: 1, paymentDate: 1 }).toArray() : [];
    if (CLOSE_OPEN_ADVANCES) {
        let advanceSum = 0;
        print("\nAnticipos abiertos a cerrar: " + advances.length);
        advances.forEach(function (p) {
            const remaining = p.remainingAmount != null ? p.remainingAmount : p.amount;
            advanceSum += Number(remaining.toString()) || 0;
            print("  " + (p.supplierName || p.supplierId) + " | " + (p.paymentDate ? p.paymentDate.toISOString().slice(0, 10) : "?") +
                  " | " + p.status + " | pago " + fmt(p.amount) + " | sin aplicar " + fmt(remaining) +
                  (p.reference ? " | ref " + p.reference : ""));
        });
        print("Total de anticipos que se cierran: " + fmt(advanceSum));
    } else {
        print("\nCLOSE_OPEN_ADVANCES = false: los anticipos abiertos se conservan.");
    }

    if (keepOpenPaymentIds.length || keepOpenInvoiceIds.length) {
        print("\nQuedan ABIERTOS para vincular manualmente:");
        db.SUPPLIER_PAYMENTS.find({ _id: { $in: keepOpenPaymentIds } }).sort({ paymentDate: 1 }).forEach(function (p) {
            print("  Pago " + (p.paymentDate ? p.paymentDate.toISOString().slice(0, 10) : "?") + " | " + p.status +
                  " | " + fmt(p.amount) + " | sin aplicar " + fmt(p.remainingAmount != null ? p.remainingAmount : p.amount) +
                  (p.reference ? " | ref " + p.reference : ""));
        });
        db.PURCHASE_INVOICES.find({ _id: { $in: keepOpenInvoiceIds } }).sort({ invoice_date: 1 }).forEach(function (i) {
            print("  Factura " + (i.invoice_number || i.invoiceNumber || i._id) + " | " +
                  (i.invoice_date ? i.invoice_date.toISOString().slice(0, 10) : "?") + " | " +
                  (i.payment_status || "SIN ESTADO") + " | total " + fmt(i.total_amount || i.totalAmount));
        });
    }

    if (DRY_RUN) {
        print("\nSIMULACIÓN: no se modificó nada. Cambia DRY_RUN = false para aplicar.");
    } else {
        // Facturas: total_paid = total; legacy_paid_amount = lo que no cubren los pagos vinculados
        const invResult = db.PURCHASE_INVOICES.updateMany(invoiceFilter, [
            { $set: {
                _total: toDec({ $ifNull: ["$total_amount", "$totalAmount"] }),
                _linked: { $reduce: {
                    input: { $ifNull: ["$linked_payments", []] },
                    initialValue: ZERO,
                    in: { $add: ["$$value", toDec("$$this.appliedAmount")] }
                } }
            } },
            { $set: {
                legacy_prev_status: { $ifNull: ["$payment_status", null] },
                legacy_prev_total_paid: { $ifNull: ["$total_paid", null] },
                legacy_paid_amount: { $max: [{ $subtract: ["$_total", "$_linked"] }, ZERO] },
                total_paid: "$_total",
                payment_status: "PAGADO",
                legacy_closed_at: "$$NOW",
                updated_at: "$$NOW"
            } },
            { $unset: ["_total", "_linked"] }
        ]);
        print("\nFacturas actualizadas: " + invResult.modifiedCount);

        if (CLOSE_OPEN_ADVANCES) {
            const payResult = db.SUPPLIER_PAYMENTS.updateMany(advanceFilter, [
                { $set: {
                    legacyPrevStatus: "$status",
                    legacyPrevRemaining: { $ifNull: ["$remainingAmount", "$amount"] },
                    legacyPrevApplied: { $ifNull: ["$appliedAmount", ZERO] },
                    status: "VINCULADO",
                    appliedAmount: "$amount",
                    remainingAmount: ZERO,
                    legacyClosed: true,
                    updatedAt: "$$NOW"
                } }
            ]);
            print("Anticipos cerrados: " + payResult.modifiedCount);
        }
    }
}

if (MODE === "ROLLBACK") {
    print("=== ROLLBACK del corte de pagos a proveedor" + (DRY_RUN ? " (SIMULACIÓN)" : "") + " ===");
    const invCount = db.PURCHASE_INVOICES.countDocuments({ legacy_closed_at: { $exists: true } });
    const payCount = db.SUPPLIER_PAYMENTS.countDocuments({ legacyClosed: true });
    print("Facturas a restaurar: " + invCount + " | Anticipos a reabrir: " + payCount);

    if (DRY_RUN) {
        print("SIMULACIÓN: no se modificó nada. Cambia DRY_RUN = false para restaurar.");
    } else {
        const invResult = db.PURCHASE_INVOICES.updateMany({ legacy_closed_at: { $exists: true } }, [
            { $set: {
                payment_status: { $ifNull: ["$legacy_prev_status", "PENDIENTE"] },
                total_paid: { $ifNull: ["$legacy_prev_total_paid", ZERO] },
                updated_at: "$$NOW"
            } },
            { $unset: ["legacy_prev_status", "legacy_prev_total_paid", "legacy_paid_amount", "legacy_closed_at"] }
        ]);
        const payResult = db.SUPPLIER_PAYMENTS.updateMany({ legacyClosed: true }, [
            { $set: {
                status: "$legacyPrevStatus",
                remainingAmount: "$legacyPrevRemaining",
                appliedAmount: "$legacyPrevApplied",
                updatedAt: "$$NOW"
            } },
            { $unset: ["legacyPrevStatus", "legacyPrevRemaining", "legacyPrevApplied", "legacyClosed"] }
        ]);
        print("Facturas restauradas: " + invResult.modifiedCount + " | Anticipos reabiertos: " + payResult.modifiedCount);
    }
}
