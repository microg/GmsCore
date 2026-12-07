import pytest
from solution import validar_dispositivo_wearos, eco_notificacoes, controles_midia, executar_aplicativos

def test_validar_dispositivo():
    assert validar_dispositivo_wearos() is True

def test_eco_notificacoes():
    assert len(eco_notificacoes()) == 2

def test_controles_midia():
    assert controles_midia()["play"] is True

def test_executar_aplicativos():
    assert len(executar_aplicativos()) == 2
