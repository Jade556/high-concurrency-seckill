package com.example.seckill.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.seckill.entity.SeckillGoods;
import com.example.seckill.mapper.SeckillGoodsMapper;
import com.example.seckill.service.SeckillGoodsService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class SeckillGoodsServiceImpl implements SeckillGoodsService {

    private final SeckillGoodsMapper seckillGoodsMapper;

    public SeckillGoodsServiceImpl(SeckillGoodsMapper seckillGoodsMapper) {
        this.seckillGoodsMapper = seckillGoodsMapper;
    }

    @Override
    public SeckillGoods getByProductId(Long productId) {
        return seckillGoodsMapper.selectOne(
                new LambdaQueryWrapper<SeckillGoods>()
                        .eq(SeckillGoods::getProductId, productId)
        );
    }

    @Override
    public boolean reduceStock(Long productId) {
        SeckillGoods goods = seckillGoodsMapper.selectByProductId(productId);
        if (goods == null || goods.getStockCount() == null || goods.getStockCount() <= 0) {
            return false;
        }
        Integer version = goods.getVersion() == null ? 0 : goods.getVersion();
        return seckillGoodsMapper.reduceStockWithVersion(productId, version) > 0;
    }

    @Override
    public boolean increaseStock(Long productId) {
        return seckillGoodsMapper.increaseStock(productId) > 0;
    }

    @Override
    public boolean isInSeckillTime(Long productId) {
        SeckillGoods goods = getByProductId(productId);
        if (goods == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        return goods.getStartTime() != null
                && goods.getEndTime() != null
                && !now.isBefore(goods.getStartTime())
                && !now.isAfter(goods.getEndTime());
    }

    @Override
    public List<SeckillGoods> listAll() {
        return seckillGoodsMapper.selectList(null);
    }
}