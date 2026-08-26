package com.example.seckill.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.seckill.entity.SeckillGoods;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface SeckillGoodsMapper extends BaseMapper<SeckillGoods> {

    @Select("""
        SELECT id, product_id, seckill_price, stock_count, start_time, end_time, version, create_time, update_time
        FROM seckill_goods
        WHERE product_id = #{productId}
        LIMIT 1
        """)
    SeckillGoods selectByProductId(@Param("productId") Long productId);

    @Update("""
        UPDATE seckill_goods
        SET stock_count = stock_count - 1,
            version = version + 1
        WHERE product_id = #{productId}
          AND stock_count > 0
          AND version = #{version}
        """)
    int reduceStockWithVersion(@Param("productId") Long productId, @Param("version") Integer version);

    @Update("""
        UPDATE seckill_goods
        SET stock_count = stock_count + 1
        WHERE product_id = #{productId}
        """)
    int increaseStock(@Param("productId") Long productId);
}