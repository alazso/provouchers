package so.alaz.provouchers.config;

import so.alaz.provouchers.voucher.VoucherCode;

import java.util.List;

/**
 * A parsed code file.
 *
 * @param settings the file's settings as a code named after its {@code code:} key or the file; in a pool this code
 *     is not redeemable and only carries the settings every listed code shares
 * @param codes the codes the file defines, in file order: {@code settings} alone, or in a pool one code per
 *     {@code codes:} entry, none for an empty list
 * @param pool whether the file lists its codes under {@code codes:}
 * @param generation how {@code /voucher gencodes} makes codes when this file is the template
 */
public record CodeFile(VoucherCode settings, List<VoucherCode> codes, boolean pool, CodeGeneration generation) {

    public CodeFile {
        codes = List.copyOf(codes);
    }
}
