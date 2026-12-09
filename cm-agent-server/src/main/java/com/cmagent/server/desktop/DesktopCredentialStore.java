package com.cmagent.server.desktop;

import java.io.IOException;
import java.util.Optional;

/**
 * 离线单机桌面版的本机凭据存储抽象。
 *
 * <p>数据库密码、JWT 签名密钥、模型凭据 AES-256 主密钥和初始管理员密码必须保存在
 * 操作系统凭据库中，不以明文落入磁盘配置文件、命令行参数或环境变量。</p>
 */
public interface DesktopCredentialStore {

    /**
     * 生成一条带固定前缀的新随机引用，并将秘密字节安全写入系统凭据库。
     *
     * @param secret 待保存的非空秘密字节，调用方在使用后应尽快擦除源数组
     * @return 用于后续读取或删除的不透明凭据引用（不含秘密本身）
     * @throws IOException 系统凭据库不可用或写入失败时抛出
     */
    String create(byte[] secret) throws IOException;

    /**
     * 按引用读取秘密字节。
     *
     * @param reference 由 {@link #create(byte[])} 返回的凭据引用
     * @return 对应的秘密字节；条目不存在时返回空
     * @throws IOException 引用非法或系统凭据库读取失败时抛出
     */
    Optional<byte[]> read(String reference) throws IOException;

    /**
     * 按引用删除凭据条目，用于初始化回滚或显式重置。
     *
     * @param reference 由 {@link #create(byte[])} 返回的凭据引用
     * @return 条目原存在并已删除返回 {@code true}，本就不存在返回 {@code false}
     * @throws IOException 引用非法或系统凭据库删除失败时抛出
     */
    boolean delete(String reference) throws IOException;
}
